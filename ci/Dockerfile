FROM eclipse-temurin:25-jdk
USER root
RUN apt-get update \
    && apt-get install -y --no-install-recommends git gh curl \
    && rm -rf /var/lib/apt/lists/*

# Use the wrapper's Gradle version without fetching its distribution during a CI job.
COPY --from=gradle:9.9.4-jdk25@sha256:252142bf1c383d09281569bafad41e4cd4e5bb1e08f275fe3e735adb761e20e4 /opt/gradle /opt/gradle
ENV PATH="/opt/gradle/bin:${PATH}"
