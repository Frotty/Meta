package de.fatox.meta.ui.components

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.OrthographicCamera
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Button
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Slider
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextField
import com.badlogic.gdx.scenes.scene2d.utils.BaseDrawable
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.scenes.scene2d.utils.FocusListener
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.Clipboard
import com.badlogic.gdx.utils.viewport.Viewport
import de.fatox.meta.api.AssetProvider
import de.fatox.meta.api.extensions.onChange
import de.fatox.meta.api.graphics.FontProvider
import de.fatox.meta.api.graphics.FontType
import de.fatox.meta.api.graphics.snapToPhysicalPixel
import de.fatox.meta.api.lang.AvailableLanguages
import de.fatox.meta.api.lang.LanguageBundle
import de.fatox.meta.error.MetaError
import de.fatox.meta.error.MetaErrorHandler
import de.fatox.meta.injection.MetaInject.Companion.global
import de.fatox.meta.reactive.ReactiveScope
import de.fatox.meta.reactive.signal
import de.fatox.meta.test.GdxTestEnvironment
import de.fatox.meta.ui.MetaColor
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.refreshFontsRecursively
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestInstance
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@TestInstance(TestInstance.Lifecycle.PER_METHOD)
internal class MetaInputComponentsTest {
	private lateinit var fontProvider: FontProvider
	private lateinit var font: BitmapFont

	@BeforeEach
	fun setUp() {
		GdxTestEnvironment.ensure()
		MetaSkin.dispose()
		font = testFont()
		MetaSkin.initialize(Skin().apply {
			add("meta.field.focus", BaseDrawable(), Drawable::class.java)
			add("default", TextField.TextFieldStyle().apply {
				this.font = this@MetaInputComponentsTest.font
				fontColor = Color.WHITE
				messageFontColor = Color.GRAY
			})
		}, installDefaults = false)
		fontProvider = object : FontProvider {
			override fun getFont(size: Int, type: FontType): BitmapFont = this@MetaInputComponentsTest.font
			override fun write(x: Float, y: Float, text: String, size: Int, type: FontType) = Unit
		}
		global(clear = true) {
			singleton<FontProvider> { fontProvider }
			singleton<LanguageBundle> {
				object : LanguageBundle {
					override val currentLanguage: AvailableLanguages = AvailableLanguages.EN
					override fun loadBundle(lang: AvailableLanguages) = Unit
					override fun get(key: String): String = key
					override fun format(key: String, vararg args: Any): String = "$key ${args.joinToString()}"
				}
			}
		}
	}

	private fun testFont(): BitmapFont {
		val data = BitmapFont.BitmapFontData().apply {
			lineHeight = 12f
			capHeight = 9f
			ascent = 9f
			descent = -4f
			spaceXadvance = 4f
		}
		return BitmapFont(data, TextureRegion(), false).apply {
			for (code in 32..126) {
				this.data.setGlyph(code, BitmapFont.Glyph().apply {
					id = code
					width = 1
					height = 1
					xadvance = 8
				})
			}
		}
	}

	@AfterEach
	fun tearDown() {
		MetaSkin.dispose()
		global(clear = true) {}
	}

	@Test
	fun `MetaActionList reactively rebuilds rows and centralizes selection`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.BUTTON, Button.ButtonStyle())
		skin.add(MetaSkin.BUTTON_PRIMARY, Button.ButtonStyle())
		skin.add(MetaSkin.BUTTON_TERTIARY, Button.ButtonStyle())
		skin.add("list", ScrollPane.ScrollPaneStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val source = signal(listOf("One", "Two"))
		val scope = ReactiveScope()
		val list = MetaActionList<String> { item, select ->
			MetaActionRow(item).onActivate(select)
		}

		list.bindItems(scope, source)
		assertEquals(2, list.rowsTable.children.size)
		list.selectItem("Two")
		assertFalse((list.rowsTable.children[0] as MetaActionRow).selectedValue.value)
		assertTrue((list.rowsTable.children[1] as MetaActionRow).selectedValue.value)

		source.value = listOf("Three")
		assertEquals(1, list.rowsTable.children.size)
		assertEquals(null, list.selectedItemValue.value)
		scope.dispose()
	}

	private fun assertDirectChildrenInside(group: Group) {
		val children = group.children
		for (i in 0 until children.size) {
			val child = children[i]
			assertTrue(child.x >= -0.01f)
			assertTrue(child.y >= -0.01f)
			assertTrue(child.x + child.width <= group.width + 0.01f)
			assertTrue(child.y + child.height <= group.height + 0.01f)
		}
	}

	@Test
	fun `spinner keeps partial text until commit and clamps on focus loss`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.SPINNER_TEXT_FIELD, TextField.TextFieldStyle(skin.get(TextField.TextFieldStyle::class.java)).apply {
			background = BaseDrawable().apply {
				leftWidth = 7f
				rightWidth = 7f
			}
		})
		skin.add(MetaSkin.SPINNER_DECREMENT, Button.ButtonStyle())
		skin.add(MetaSkin.SPINNER_INCREMENT, Button.ButtonStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val model = MetaIntSpinnerModel(initial = 248, min = 128, max = 512)
		val spinner = MetaSpinner(model)

		spinner.textField.setText("")
		assertEquals(248, model.value)
		assertEquals("", spinner.textField.text)
		spinner.textField.setText("2")
		assertEquals(248, model.value)
		assertEquals("2", spinner.textField.text)

		spinner.textField.setText("200")
		spinner.textField.fire(FocusListener.FocusEvent().apply {
			type = FocusListener.FocusEvent.Type.keyboard
			isFocused = false
		})
		assertEquals(200, model.value)
		assertEquals("200", spinner.textField.text)
		assertEquals(0, spinner.textField.cursorPosition)

		spinner.textField.setText("999")
		spinner.commitText()
		assertEquals(512, model.value)
		assertEquals("512", spinner.textField.text)
		spinner.setSize(112f, 40f)
		spinner.layout()
		assertDirectChildrenInside(spinner)
	}

	@Test
	fun `spinner preferred width follows bounds and fractional precision`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.SPINNER_TEXT_FIELD, TextField.TextFieldStyle(skin.get(TextField.TextFieldStyle::class.java)).apply {
			background = BaseDrawable().apply {
				leftWidth = 7f
				rightWidth = 7f
			}
		})
		skin.add(MetaSkin.SPINNER_DECREMENT, Button.ButtonStyle())
		skin.add(MetaSkin.SPINNER_INCREMENT, Button.ButtonStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val short = MetaSpinner(MetaIntSpinnerModel(1, 0, 9))
		val wide = MetaSpinner(MetaIntSpinnerModel(1, 0, 2048))
		val fractional = MetaSpinner(MetaFloatSpinnerModel(1f, 0f, 30f, 0.25f))

		assertTrue(wide.prefWidth > short.prefWidth)
		assertTrue(fractional.prefWidth > short.prefWidth)
		assertEquals(Align.center, fractional.textField.alignment)
	}

	@Test
	fun `slider flex layout and value signal stay bidirectional`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.ICON_BUTTON, Button.ButtonStyle())
		skin.add(MetaSkin.SLIDER_HORIZONTAL, Slider.SliderStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val control = SliderWithButtons(0f, 10f, 1f, false, stubAssetProvider())
		control.setSize(120f, 40f)

		control.layout()
		control.valueValue.value = 7f

		assertEquals(7f, control.value)
		assertDirectChildrenInside(control)
		control.valueValue.value = 99f
		assertEquals(10f, control.value)
		assertEquals(10f, control.valueValue.value)
	}

	@Test
	fun `spinner invalid edit restores committed value when committed or cancelled`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.SPINNER_TEXT_FIELD, TextField.TextFieldStyle(skin.get(TextField.TextFieldStyle::class.java)))
		skin.add(MetaSkin.SPINNER_DECREMENT, Button.ButtonStyle())
		skin.add(MetaSkin.SPINNER_INCREMENT, Button.ButtonStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val spinner = MetaSpinner(MetaIntSpinnerModel(initial = 248, min = 128, max = 512))

		spinner.textField.setText("")
		spinner.commitText()
		assertEquals("248", spinner.textField.text)
		spinner.textField.setText("not a number")
		spinner.cancelTextEdit()
		assertEquals("248", spinner.textField.text)
	}

	@Test
	fun `compact action row keeps overflow chrome inset from row bounds`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.BUTTON_TERTIARY, Button.ButtonStyle())
		skin.add(MetaSkin.IMAGE_BUTTON, Button.ButtonStyle())
		skin.add("meta.imageButton.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.imageButton.down", BaseDrawable(), Drawable::class.java)
		skin.add("meta.imageButton.disabled", BaseDrawable(), Drawable::class.java)
		skin.add("meta.tooltip", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val row = MetaActionRow("Level", actions = {})

		row.setSize(240f, MetaActionRowDensity.COMPACT.height)
		row.validate()

		val actionButton = requireNotNull(row.actionsButton)
		assertEquals(28f, actionButton.height)
		assertTrue(actionButton.height < row.height)
	}

	@Test
	fun `action row preserves hover input for an interactive trailing actor`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.BUTTON_TERTIARY, Button.ButtonStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val trailing = MetaTable()

		MetaActionRow("Level", trailing = trailing, interactiveTrailing = true)

		assertTrue(trailing.touchable != Touchable.disabled)
	}

	@Test
	fun `nested button click is owned by the child rather than its composed row`() {
		val owner = Group()
		val nestedButton = Button(Button.ButtonStyle())
		val plainChild = Actor()
		owner.addActor(nestedButton)
		owner.addActor(plainChild)

		assertTrue(InputEvent().apply { target = nestedButton }.targetsNestedButton(owner))
		assertFalse(InputEvent().apply { target = plainChild }.targetsNestedButton(owner))
	}

	@Test
	fun `nested button touch down does not press its button container parent`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.BUTTON_SECONDARY, Button.ButtonStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val parent = MetaButtonContainer()
		val nestedButton = Button(Button.ButtonStyle())
		parent.add(nestedButton)
		parent.setSize(200f, 40f)
		parent.validate()
		val stage = Stage(TestViewport(), noopBatch())
		stage.addActor(parent)
		val event = InputEvent().apply {
			type = InputEvent.Type.touchDown
			button = 0
			pointer = 0
			this.stage = stage
		}

		nestedButton.fire(event)

		assertTrue(event.isStopped)
		assertFalse(parent.clickListener.isPressed)
		stage.dispose()
	}

	@Test
	fun `a detached nested button no longer stops touches in its new parent`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.BUTTON_SECONDARY, Button.ButtonStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val formerParent = MetaButtonContainer()
		val button = Button(Button.ButtonStyle())
		formerParent.add(button)
		val newParent = Group().apply { addActor(button) }
		val stage = Stage(TestViewport(), noopBatch())
		stage.addActor(newParent)
		try {
			val event = InputEvent().apply {
				type = InputEvent.Type.touchDown
				this.button = 0
				this.stage = stage
			}
			button.fire(event)
			assertFalse(event.isStopped)
		} finally {
			stage.dispose()
		}
	}

	@Test
	fun `button container installs nested button isolation only once`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.BUTTON_SECONDARY, Button.ButtonStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val parent = MetaButtonContainer()
		val nestedButton = Button(Button.ButtonStyle())
		parent.add(nestedButton)
		parent.setSize(200f, 40f)

		parent.validate()
		val listenerCount = nestedButton.listeners.size
		repeat(5) {
			parent.invalidate()
			parent.validate()
		}

		assertEquals(listenerCount, nestedButton.listeners.size)
	}

	@Test
	fun `action row long title does not increase responsive preferred width`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.BUTTON_TERTIARY, Button.ButtonStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val short = MetaActionRow("Short")
		val long = MetaActionRow("A very long level name that must be ellipsized inside a narrow dock")
		val wideTrailing = MetaTable().apply { add().width(120f) }
		val withWideTrailing = MetaActionRow("Short", trailing = wideTrailing)

		assertEquals(short.prefWidth, long.prefWidth)
		assertNotEquals(short.prefWidth, withWideTrailing.prefWidth)
	}

	@Test
	fun `text signals start with filtered text and follow append and cut with validation`() {
		assertEquals("abc", MetaTextField("ab\nc").textValue.peek())
		val validator = MetaInputValidator.fromPredicate("Too long") { it.length < 3 }
		for (events in listOf(false, true)) {
			val field = MetaInputField("a\nb")
			val area = MetaTextArea("ab")
			field.addValidator(validator)
			area.addValidator(validator)
			val clipboard = object : Clipboard {
				private var value = ""
				override fun getContents() = value
				override fun setContents(content: String) { value = content }
				override fun hasContents() = value.isNotEmpty()
			}
			for (widget in listOf(field, area)) {
				widget.setProgrammaticChangeEvents(events)
				widget.setClipboard(clipboard)
				widget.appendText("c")
				assertEquals("abc", widget.text)
			}
			assertEquals("abc", field.textValue.peek())
			assertEquals("abc", area.textValue.peek())
			assertFalse(field.isInputValid)
			assertFalse(area.isInputValid)
			for (widget in listOf(field, area)) {
				widget.setSelection(0, 1)
				widget.cut()
				assertEquals("bc", widget.text)
			}
			assertEquals("bc", field.textValue.peek())
			assertEquals("bc", area.textValue.peek())
			assertTrue(field.isInputValid)
			assertTrue(area.isInputValid)
		}
	}

	@Test
	fun `restoring a valid field never publishes the rejected value`() {
		val field = MetaInputField("a\nb")
		field.addValidator(MetaInputValidator.fromPredicate("Too long") { it.length < 3 })
		field.setRestoreLastValid(true)
		val scope = ReactiveScope()
		try {
			var changes = 0
			scope.subscribe(field.textValue) { changes++ }
			field.appendText("c")
			assertEquals("ab", field.text)
			assertEquals(field.text, field.textValue.peek())
			assertTrue(field.isInputValid)
			assertEquals(0, changes)
		} finally {
			scope.dispose()
		}
	}

	@Test
	fun `a parent veto never publishes a tentative edit to text or validation subscribers`() {
		val stage = Stage(TestViewport(), noopBatch())
		val scope = ReactiveScope()
		try {
			val field = MetaInputField("ab")
			val area = MetaTextArea("ab")
			val validator = MetaInputValidator.fromPredicate("Too long") { it.length < 3 }
			field.addValidator(validator)
			area.addValidator(validator)
			var changes = 0
			scope.subscribe(field.textValue) { changes++ }
			scope.subscribe(field.inputValidValue) { changes++ }
			scope.subscribe(area.textValue) { changes++ }
			scope.subscribe(area.inputValidValue) { changes++ }
			val veto = object : ChangeListener() {
				override fun changed(event: ChangeEvent, actor: Actor) = event.cancel()
			}
			stage.root.addListener(veto)
			for (widget in listOf(field, area)) {
				stage.addActor(widget)
				stage.keyboardFocus = widget
				stage.keyTyped('x')
				assertEquals("ab", widget.text)
			}
			assertEquals(0, changes)
			assertEquals("ab", field.textValue.peek())
			assertEquals("ab", area.textValue.peek())
			assertTrue(field.isInputValid)
			assertTrue(area.isInputValid)
			stage.root.removeListener(veto)
			for (widget in listOf(field, area)) {
				stage.keyboardFocus = widget
				stage.keyTyped('x')
				assertEquals(3, widget.text.length)
			}
			assertEquals(4, changes)
			assertEquals(field.text, field.textValue.peek())
			assertEquals(area.text, area.textValue.peek())
			assertFalse(field.isInputValid)
			assertFalse(area.isInputValid)
		} finally {
			scope.dispose()
			stage.dispose()
		}
	}

	@Test
	fun `MetaInputField exposes reactive text and invalid style state`() {
		val field = MetaInputField("start", fontProvider = fontProvider, placeholder = "Name")
		val validStyle = field.style

		assertEquals("start", field.textValue.value)

		field.setText("changed")
		assertEquals("changed", field.textValue.value)

		field.setInputValid(false)
		assertFalse(field.inputValidValue.value)
		assertNotSame(validStyle, field.style)

		val invalidStyle = field.style
		field.setInputValid(true)
		assertTrue(field.inputValidValue.value)
		assertNotSame(invalidStyle, field.style)
	}

	@Test
	fun `MetaTextArea validates text and tracks reactive state`() {
		val area = MetaTextArea("ok", fontProvider = fontProvider)
		area.addValidator(object : MetaInputValidator() {
			override fun validateInput(input: String, errors: MetaErrorHandler) {
				if (input.length < 3) errors.add(MetaError("Too short", ""))
			}
		})

		assertFalse(area.inputValidValue.value)

		area.setText("long enough")

		assertEquals("long enough", area.textValue.value)
		assertTrue(area.inputValidValue.value)
	}

	@Test
	fun `validator factories cover required and domain-specific input`() {
		val required = MetaInputValidator.required("Required")
		val lowercase = MetaInputValidator.fromPredicate("Lowercase only") { input ->
			input.isNotEmpty() && input.all { it.isLowerCase() }
		}

		assertFalse(required.validateInput("  "))
		assertTrue(required.validateInput("value"))
		assertTrue(lowercase.validateInput("meta"))
		assertFalse(lowercase.validateInput("Meta"))
	}

	@Test
	fun `MetaInputLayout binds label helper and validation feedback for each presentation`() {
		val layout = MetaInputLayout.field(
			labelText = "Name",
			text = "Al",
			helperText = "Shown below",
			fontProvider = fontProvider,
		)
		layout.addValidator(object : MetaInputValidator() {
			override fun validateInput(input: String, errors: MetaErrorHandler) {
				if (input.length < 2) errors.add(MetaError("Need two characters", ""))
			}
		})

		assertEquals("Name", layout.label.text.toString())
		assertEquals("Shown below", layout.feedback.text.toString())
		assertTrue(layout.feedback.isVisible)

		layout.input.setText("")
		assertFalse(layout.inputValidValue.value)
		assertEquals("Need two characters", layout.feedback.text.toString())
		assertEquals(MetaColor.NEGATIVE, layout.feedback.color)

		layout.labelTextValue.value = "Renamed"
		assertEquals("Renamed", layout.label.text.toString())
	}

	@Test
	fun `MetaInputLayout collapses an empty feedback row`() {
		val layout = MetaInputLayout.field(labelText = "Name", fontProvider = fontProvider)
		layout.pack()
		val withoutFeedback = layout.prefHeight

		layout.setHelperText("Helpful context")
		layout.pack()

		assertTrue(layout.feedback.isVisible)
		assertTrue(layout.prefHeight > withoutFeedback)

		layout.setHelperText("")
		layout.pack()
		assertFalse(layout.feedback.isVisible)
		assertEquals(withoutFeedback, layout.prefHeight)
	}

	@Test
	fun `MetaIconTextButton is horizontal by default and supports explicit tiles`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.BUTTON, Button.ButtonStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)

		val action = MetaIconTextButton("Open", BaseDrawable())
		val tile = MetaIconTextButton("Open", BaseDrawable(), vertical = true)

		assertEquals(0, action.rows)
		assertEquals(2, action.cells.size)
		assertEquals(1, tile.rows)
	}

	@Test
	@Suppress("DEPRECATION")
	fun `legacy validatable field survives TextField constructor callback`() {
		val field = MetaValidatableTextField("initial", fontProvider = fontProvider)
		field.addValidator(object : MetaInputValidator() {
			override fun validateInput(input: String, errors: MetaErrorHandler) {
				if (input.isEmpty()) errors.add(MetaError("Required", ""))
			}
		})

		assertEquals("initial", field.text)
		assertTrue(field.isInputValid)

		field.setText("")

		assertFalse(field.isInputValid)
	}

	@Test
	fun `button model signals remain bidirectional after shared state refactor`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.BUTTON_SECONDARY, Button.ButtonStyle())
		skin.add(MetaSkin.ICON_BUTTON, Button.ButtonStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val textButton = MetaTextButton("Save")
		val iconButton = MetaIconButton(BaseDrawable())

		textButton.checkedValue.value = true
		textButton.disabledValue.value = true
		iconButton.checkedValue.value = true

		assertTrue(textButton.isChecked)
		assertTrue(textButton.isDisabled)
		assertEquals(Touchable.disabled, textButton.touchable)
		assertTrue(iconButton.isChecked)

		textButton.isChecked = false
		textButton.isDisabled = false
		iconButton.isChecked = false

		assertFalse(textButton.checkedValue.value)
		assertFalse(textButton.disabledValue.value)
		assertFalse(iconButton.checkedValue.value)
	}

	@Test
	fun `disabled button presentation includes children added or replaced later`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.BUTTON_SECONDARY, Button.ButtonStyle())
		skin.add(MetaSkin.ICON_BUTTON, Button.ButtonStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val container = MetaButtonContainer().apply { isDisabled = true }
		val lateChild = Actor().apply { color.set(Color.WHITE) }
		val iconButton = MetaIconButton(BaseDrawable()).apply { isDisabled = true }

		container.add(lateChild)
		iconButton.setIcon(BaseDrawable())

		assertEquals(MetaColor.TEXT_DISABLED, lateChild.color)
		val iconContainer = iconButton.children.first() as com.badlogic.gdx.scenes.scene2d.ui.Container<*>
		assertEquals(MetaColor.TEXT_DISABLED, iconContainer.actor.color)
	}

	@Test
	fun `wide icon text button centers icon and label as one action`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.BUTTON, Button.ButtonStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)
		val icon = BaseDrawable().apply { minWidth = 20f; minHeight = 20f }
		val button = MetaIconTextButton("Reset", icon).apply {
			setSize(220f, 56f)
			validate()
		}

		val first = button.children[0]
		val last = button.children[1]
		val contentCenter = (first.x + last.x + last.width) / 2f
		assertEquals(button.width / 2f, contentCenter, 0.5f)
	}

	@Test
	fun `writable input signals update their widgets`() {
		val field = MetaTextField("before", fontProvider = fontProvider)
		val area = MetaTextArea("before", fontProvider = fontProvider)

		field.textValue.value = "field after"
		field.disabledValue.value = true
		area.textValue.value = "area after"

		assertEquals("field after", field.text)
		assertTrue(field.isDisabled)
		assertEquals("area after", area.text)
	}

	@Test
	fun `button labels truncate instead of drawing outside constrained buttons`() {
		val skin = MetaSkin.skin()
		skin.add(MetaSkin.BUTTON, Button.ButtonStyle())
		skin.add("meta.button.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.button.focusOver", BaseDrawable(), Drawable::class.java)

		val textButton = MetaTextButton("A button label that cannot fit").apply {
			setSize(100f, 32f)
			validate()
		}
		val iconButton = MetaIconTextButton("A button label that cannot fit", BaseDrawable()).apply {
			setSize(120f, 32f)
			validate()
		}
		val textLabel = textButton.children.first() as MetaLabel
		val iconLabel = iconButton.children[1] as MetaLabel

		assertTrue(textLabel.glyphLayout.width <= textLabel.width)
		assertTrue(iconLabel.glyphLayout.width <= iconLabel.width)
	}

	@Test
	fun `refreshFontsRecursively re-fetches fonts into nested Meta widgets after a rebuild`() {
		val secondFont = testFont()
		var currentFont = font
		val switchingProvider = object : FontProvider {
			override fun getFont(size: Int, type: FontType): BitmapFont = currentFont
			override fun write(x: Float, y: Float, text: String, size: Int, type: FontType) = Unit
		}
		val field = MetaInputField("text", fontProvider = switchingProvider)
		val root = Group().apply { addActor(Table().apply { add(field) }) }
		assertSame(font, field.style.font)

		// Simulate a UI-scale change: the provider now hands out a re-rasterized font instance.
		currentFont = secondFont
		root.refreshFontsRecursively()

		assertSame(secondFont, field.style.font)
		assertSame(secondFont, field.style.messageFont)
		// The invalid-state style clone must be refreshed too, or invalid fields would draw a disposed font.
		field.setInputValid(false)
		assertSame(secondFont, field.style.font)
	}

	@Test
	fun `measurement and reattachment follow the configured font provider`() {
		val secondFont = testFont().apply { data.setScale(2f) }
		var currentFont = font
		var generation = 0
		val rebuildingProvider = object : FontProvider {
			override fun getFont(size: Int, type: FontType): BitmapFont = currentFont
			override fun write(x: Float, y: Float, text: String, size: Int, type: FontType) = Unit
			override val fontGeneration: Int get() = generation
		}
		val field = MetaInputField("text", fontProvider = rebuildingProvider)
		val measuredField = MetaTextField("text", fontProvider = rebuildingProvider)
		val area = object : MetaTextArea("one two three four five", fontProvider = rebuildingProvider) {
			fun measureLines(): Int {
				calculateOffsets()
				return lines
			}
		}.apply { setSize(64f, 100f) }
		val fieldHeight = measuredField.prefHeight
		val areaHeight = area.prefHeight
		val areaLines = area.measureLines()
		val tabContent = Table().apply { add(field) }
		val stage = Stage(TestViewport(), noopBatch())
		stage.addActor(tabContent)
		assertSame(font, field.style.font)

		// Simulate a UI-scale change while the "tab content" is detached: the provider rebuilds its fonts and the
		// renderer's refresh walk never reaches this subtree before the old generation is disposed.
		tabContent.remove()
		currentFont = secondFont
		generation++

		assertSame(font, measuredField.style.font)
		assertSame(font, area.style.font)
		assertTrue(measuredField.prefHeight > fieldHeight)
		assertTrue(area.prefHeight > areaHeight)
		assertTrue(area.measureLines() > areaLines)
		assertSame(secondFont, measuredField.style.font)
		assertSame(secondFont, area.style.font)

		assertSame(font, field.style.font)
		stage.addActor(tabContent)
		assertSame(secondFont, field.style.font)
		stage.dispose()
	}

	@Test
	fun `MetaCheckBox external signal write updates isChecked and check glyph without consumer events`() {
		installCheckboxSkin()
		val checkBox = MetaCheckBox(stubAssetProvider(), initialChecked = false)
		var consumerChangeEvents = 0
		checkBox.onChange { consumerChangeEvents++ }

		assertFalse(checkBox.isChecked)
		assertEquals(0, checkBox.children.size)

		checkBox.checkedValue.value = true
		assertTrue(checkBox.isChecked)
		assertEquals(1, checkBox.children.size)

		checkBox.checkedValue.value = false
		assertFalse(checkBox.isChecked)
		assertEquals(0, checkBox.children.size)

		// Signal writes are programmatic state sync; they must not fire consumer ChangeEvents.
		assertEquals(0, consumerChangeEvents)
	}

	@Test
	fun `MetaCheckBox disabled signal updates interaction state`() {
		installCheckboxSkin()
		val checkBox = MetaCheckBox(stubAssetProvider())

		checkBox.disabledValue.value = true

		assertTrue(checkBox.isDisabled)
		assertEquals(com.badlogic.gdx.scenes.scene2d.Touchable.disabled, checkBox.touchable)
	}

	@Test
	fun `MetaCheckBox click round-trips into the signal and glyph`() {
		installCheckboxSkin()
		val checkBox = MetaCheckBox(stubAssetProvider(), initialChecked = false)

		// Emulate the user-click path: Button's ClickListener sets the checked state and fires a ChangeEvent.
		checkBox.setProgrammaticChangeEvents(true)
		checkBox.isChecked = true

		assertTrue(checkBox.checkedValue.value)
		assertEquals(1, checkBox.children.size)

		checkBox.isChecked = false
		assertFalse(checkBox.checkedValue.value)
		assertEquals(0, checkBox.children.size)
	}

	@Test
	fun `MetaCheckBox check glyph is centered without a font-specific bottom gap`() {
		installCheckboxSkin()
		val checkBox = MetaCheckBox(stubAssetProvider(), initialChecked = true)
		checkBox.setSize(30f, 30f)
		checkBox.validate()

		val checkIcon = checkBox.children.first()
		assertEquals((30f - checkIcon.height) * 0.5f, checkIcon.y, 0.001f)
	}

	@Test
	fun `MetaLabel adopts rebuilt font scale and snaps local baseline to physical pixels`() {
		val rebuiltFont = testFont().apply { data.setScale(0.8f) }
		var currentFont = font
		val switchingProvider = object : FontProvider {
			override fun getFont(size: Int, type: FontType): BitmapFont = currentFont
			override fun write(x: Float, y: Float, text: String, size: Int, type: FontType) = Unit
		}
		global(clear = true) { singleton<FontProvider> { switchingProvider } }
		val label = object : MetaLabel("Scale test") {
			fun cachedFont(): BitmapFont = activeFont
		}
		assertSame(font, label.cachedFont())

		currentFont = rebuiltFont
		label.refreshFont()

		assertSame(rebuiltFont, label.cachedFont())
		assertEquals(0.8f, label.getFontScaleX())
		label.fitTextToWidth(label.prefWidth * 0.75f)
		assertEquals(0.6f, label.getFontScaleX(), 0.001f)
		assertEquals(0.6f, label.getFontScaleY(), 0.001f)
		label.fitTextToWidth(label.prefWidth * 0.1f)
		assertEquals(0.56f, label.getFontScaleX(), 0.001f)
		label.setText("x")
		label.fitTextToWidth(label.prefWidth * 2f)
		assertEquals(0.8f, label.getFontScaleX(), 0.001f)
		label.setFontScale(0.8f)
		val fittedWidth = label.prefWidth * 0.9f
		label.fitTextToWidth(fittedWidth)
		currentFont = testFont().apply { data.setScale(1f) }
		label.refreshFont()
		assertTrue(label.prefWidth <= fittedWidth + 0.001f)
		assertTrue(label.getFontScaleX() < 1f)
		label.setFontScale(0.8f)
		label.setText("A longer label")
		val translatedWidth = label.prefWidth * 0.9f
		label.fitTextToWidth(translatedWidth)
		label.setText("Longer localized")
		assertTrue(label.prefWidth <= translatedWidth + 0.001f)
		label.setText("Short")
		assertEquals(0.8f, label.getFontScaleX(), 0.001f)
		val snapped = snapToPhysicalPixel(17f, 1.25f)
		assertEquals(21f, snapped * 1.25f, 0.0001f)
	}

	private fun installCheckboxSkin() {
		val skin = MetaSkin.skin()
		skin.add("meta.checkbox.focus", BaseDrawable(), Drawable::class.java)
		skin.add("meta.checkbox.onFocus", BaseDrawable(), Drawable::class.java)
		skin.add(MetaSkin.CHECKBOX, Button.ButtonStyle())
	}

	private fun noopBatch(): Batch {
		val projection = Matrix4()
		val transform = Matrix4()
		return Proxy.newProxyInstance(
			Batch::class.java.classLoader,
			arrayOf(Batch::class.java),
		) { _, method, _ ->
			when (method.name) {
				"getProjectionMatrix" -> projection
				"getTransformMatrix" -> transform
				"isBlendingEnabled" -> true
				"isDrawing" -> false
				"getBlendSrcFunc", "getBlendDstFunc", "getBlendSrcFuncAlpha", "getBlendDstFuncAlpha" -> 0
				else -> null
			}
		} as Batch
	}

	private class TestViewport : Viewport() {
		init {
			camera = OrthographicCamera()
			setWorldSize(800f, 600f)
		}

		override fun update(screenWidth: Int, screenHeight: Int, centerCamera: Boolean) {
			setScreenBounds(0, 0, screenWidth, screenHeight)
			if (centerCamera) camera.position.set(worldWidth * 0.5f, worldHeight * 0.5f, 0f)
			camera.update()
		}
	}

	private fun stubAssetProvider(): AssetProvider = object : AssetProvider {
		override fun loadPackedAssetsFromFolder(folder: FileHandle): Boolean = false
		override fun loadRawAssetsFromFolder(folder: FileHandle): Boolean = false
		override fun <T : Any> load(name: String, type: Class<T>) = Unit
		override fun <T : Any> getResource(fileName: String, type: Class<T>, index: Int): T =
			error("Not used in tests")

		override fun getDrawable(name: String): Drawable = BaseDrawable()
		override fun finish() = Unit
		override fun loadAnimationFrames(baseName: String, frames: Int): Array<out TextureRegion> = Array()
	}
}
