// Discover origin branches, origin PR heads and new v* tags. No fork PRs on shared agents.
pipeline {
    agent {
        dockerfile {
            filename 'ci/Dockerfile'
            args '-u root --entrypoint=""'
        }
    }
    options {
        timestamps()
        timeout(time: 45, unit: 'MINUTES')
        disableConcurrentBuilds(abortPrevious: env.CHANGE_ID != null)
        buildDiscarder(logRotator(numToKeepStr: '30', artifactDaysToKeepStr: '14'))
    }
    environment {
        // Docker Pipeline mounts the job's sibling temporary directory across runs.
        // Keep dependency caches there so git clean can still wipe the checkout.
        GRADLE_USER_HOME = "${env.WORKSPACE}@tmp/meta-gradle"
    }
    stages {
        stage('Toolchain') {
            steps {
                sh '''
                    set -eu
                    java -version
                    git config --global --add safe.directory "$WORKSPACE"
                    git clean -fdx -q
                    expected="$(sed -n 's|^distributionUrl=.*/gradle-\\(.*\\)-bin\\.zip$|\\1|p' gradle/wrapper/gradle-wrapper.properties)"
                    version="$(gradle --version)"
                    printf '%s\\n' "$version"
                    if [ -z "$expected" ] || ! printf '%s\\n' "$version" | grep -Fxq "Gradle $expected"; then
                        echo "The CI image must use the Gradle version pinned by the wrapper ($expected)." >&2
                        exit 1
                    fi
                '''
            }
        }
        stage('Compile and validate') {
            steps {
                sh '''
                    gradle verifyKotlinIterationSafety verifyNoDuplicateClasses \\
                        :runtime:compileKotlin :runtime-desktop:compileKotlin :editor:compileKotlin :editor-desktop:compileKotlin \\
                        :runtime:metadataSmokeClasses :editor-desktop:graphicsSmokeClasses --no-daemon --stacktrace
                '''
            }
        }
        stage('Android runtime compile') {
            steps { sh 'gradle -p ci/android-consumer :runtime-android:compileKotlin --no-daemon --stacktrace' }
        }
        stage('Tests') {
            steps { sh 'gradle platformFailureTest :editor:test :runtime:reactiveCoverage -PreactiveFuzzSeeds=4096 --no-daemon --stacktrace' }
        }
        stage('Frame budgets') {
            steps { sh 'gradle :runtime:perfCheck --no-daemon --stacktrace' }
        }
        stage('Release') {
            when {
                allOf {
                    not { changeRequest() }
                    expression { return env.TAG_NAME?.startsWith('v') }
                }
            }
            steps {
                withCredentials([usernamePassword(credentialsId: 'token',
                        usernameVariable: 'GITHUB_ACTOR', passwordVariable: 'GH_TOKEN')]) {
                    sh '''
                        set -eu
                        gh release create "$TAG_NAME" --repo Frotty/Meta --target "$GIT_COMMIT" --generate-notes --title "$TAG_NAME"
                    '''
                }
                // JitPack warming was informational in Actions too.
                sh 'curl --fail --silent --show-error --location "https://jitpack.io/com/github/Frotty/Meta/$TAG_NAME/" -o /dev/null || echo "JitPack warm-up failed; the release was published."'
            }
        }
    }
    post {
        always {
            junit allowEmptyResults: true, testResults: '**/build/test-results/test/*.xml,**/build/test-results/audioContextTest/*.xml,**/build/test-results/perfCheck/*.xml'
        }
        failure {
            archiveArtifacts allowEmptyArchive: true, artifacts: '**/build/reports/tests/**,runtime/build/reports/jacoco/**'
        }
        cleanup {
            sh '''
                if [ -d "$GRADLE_USER_HOME" ]; then
                    # The agent runs as root; let the Jenkins workspace owner clean up orphaned jobs.
                    chown -R --reference="$WORKSPACE" "$GRADLE_USER_HOME"
                fi
                chmod -R a+rwX "$WORKSPACE" 2>/dev/null || true
            '''
        }
    }
}
