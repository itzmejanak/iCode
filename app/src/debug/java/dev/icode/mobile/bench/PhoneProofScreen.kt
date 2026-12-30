package dev.icode.mobile.bench

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView

/**
 * The native test screen: Android's own fields, and a list that uses its rows again. Like the web page it
 * reports every change of its items and a beat in between, with what its own code was told ([ProofItem.heard]).
 */
@SuppressLint("SetTextI18n") // Read by the proof runs, never by a user.
class PhoneProofScreen : Activity() {
    private var run = 0
    private val shown = linkedMapOf<String, () -> String>()
    private val heard = mutableMapOf<String, String>()
    private var last: Map<String, ProofItem>? = null
    private val beat = object : Runnable {
        override fun run() {
            report(always = true)
            window.decorView.postDelayed(this, BEAT_MILLIS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        show(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        show(intent)
    }

    override fun onDestroy() {
        window.decorView.removeCallbacks(beat)
        super.onDestroy()
    }

    private fun show(intent: Intent) {
        window.decorView.removeCallbacks(beat)
        run = intent.getIntExtra(RUN, 0)
        shown.clear()
        heard.clear()
        last = null
        val content = when (intent.getStringExtra(CASE)) {
            ProofCase.People.id -> people()
            ProofCase.Silent.id -> silent()
            ProofCase.Over.id -> over()
            else -> form()
        }
        content.fitsSystemWindows = true
        setContentView(content)
        // So that whoever reads the screen knows this one from the one before it.
        title = "${PhoneProofReceiver.TITLE} $run"
        shown.forEach { (name, now) -> heard[name] = now() }
        window.decorView.post(beat)
    }

    private fun form(): View = column().run {
        words("First question")
        field("first", hint = "Your answer")
        words("Second question")
        field("second", hint = "Your answer")
        words("Notes")
        field("notes", hint = "Notes", lines = true)
        @Suppress("UseSwitchCompatOrMaterialCode") // Android's own switch, on a screen no user sees.
        val mail = Switch(this@PhoneProofScreen).apply { text = "Daily mail" }
        shown["mail"] = { if (mail.isChecked) "on" else "off" }
        mail.setOnCheckedChangeListener { _, on -> hear("mail", if (on) "on" else "off") }
        add(mail)
        val sizes = listOf("Small", "Medium", "Large")
        val size = Spinner(this@PhoneProofScreen).apply { adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, sizes) }
        shown["size"] = { size.selectedItem.toString() }
        size.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = hear("size", sizes[position])
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        add(size)
        counts("save", Button(context), "Save")
        ScrollView(context).also { it.addView(this) }
    }

    /** A button that takes a click and does nothing with it, as an app does that draws its controls itself; and one that does its work unseen. */
    private fun silent(): View = column().run {
        words("Notes")
        field("notes", hint = "Notes")
        counts("deaf", object : Button(context) {
            override fun performAccessibilityAction(action: Int, arguments: Bundle?) = action == AccessibilityNodeInfo.ACTION_CLICK || super.performAccessibilityAction(action, arguments)
        }, "Deaf")
        counts("save", Button(context), "Save")
        this
    }

    /** A word is selected in each before it is typed over; the words around it have to stay. */
    private fun over(): View = column().run {
        listOf("title" to false, "notes" to true).forEach { (name, lines) ->
            words(name.replaceFirstChar(Char::uppercase))
            val field = field(name, hint = "", lines).apply { setText("Keep OLD end") }
            add(Button(context).apply {
                text = "Pick in $name"
                isAllCaps = false
                setOnClickListener { field.requestFocus(); field.text.indexOf("OLD").let { field.setSelection(it, it + 3) } }
            })
        }
        this
    }

    private fun LinearLayout.counts(name: String, button: Button, text: String) {
        var taps = 0
        shown[name] = { taps.toString() }
        button.text = text
        button.isAllCaps = false
        button.setOnClickListener { taps++; hear(name, taps.toString()) }
        add(button)
    }

    /** Forty rows, and only as many views as fit: a row that leaves the screen comes back as another person's. */
    private fun people(): View {
        val followed = BooleanArray(PEOPLE)
        fun word(person: Int) = if (followed[person]) "Following" else "Follow"
        repeat(PEOPLE) { person -> shown["person ${person + 1}"] = { word(person) } }
        val list = ListView(this)
        list.adapter = object : BaseAdapter() {
            override fun getCount() = PEOPLE
            override fun getItem(position: Int): Any = position
            override fun getItemId(position: Int) = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView as? LinearLayout ?: LinearLayout(this@PhoneProofScreen).apply {
                    setPadding(space, space / 2, space, space / 2)
                    addView(TextView(context), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(Button(context).apply { isAllCaps = false })
                }
                (row.getChildAt(0) as TextView).text = "Person ${position + 1}"
                (row.getChildAt(1) as Button).run {
                    text = word(position)
                    setOnClickListener {
                        followed[position] = !followed[position]
                        hear("person ${position + 1}", word(position))
                        notifyDataSetChanged()
                    }
                }
                return row
            }
        }
        return list
    }

    private val space get() = (SPACE_DP * resources.displayMetrics.density).toInt()

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(space, space, space, space)
    }

    private fun LinearLayout.add(view: View) = addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = space })

    private fun LinearLayout.words(text: String) = addView(TextView(context).apply { this.text = text })

    private fun LinearLayout.field(name: String, hint: String, lines: Boolean = false): EditText {
        val field = EditText(context).apply {
            this.hint = hint
            // Android would keep the text of one run for the next.
            isSaveEnabled = false
            inputType = InputType.TYPE_CLASS_TEXT or (if (lines) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        }
        shown[name] = { field.text.toString() }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable?) = hear(name, text.toString())
        })
        add(field)
        return field
    }

    private fun hear(name: String, text: String) {
        heard[name] = text
        report(always = false)
    }

    private fun report(always: Boolean) {
        val now = shown.mapValues { (name, text) -> ProofItem(text(), heard[name].orEmpty()) }
        val changed = now != last
        last = now
        if (changed || always) reports.say(run, System.currentTimeMillis(), now.takeIf { changed })
    }

    internal companion object {
        private const val CASE = "case"
        private const val RUN = "run"
        private const val BEAT_MILLIS = 250L
        private const val SPACE_DP = 16
        private const val PEOPLE = 40

        /** What every test page says, this one and those of [PhoneProofServer]. */
        val reports = ProofReports()

        fun intent(context: Context, case: ProofCase, run: Int): Intent = Intent(context, PhoneProofScreen::class.java)
            .putExtra(CASE, case.id).putExtra(RUN, run)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
}
