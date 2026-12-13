package com.ravi.planner.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

fun Context.column(vararg views: View) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    views.forEach { addView(it) }
}

fun Context.row(vararg views: View) = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    views.forEach { addView(it) }
}

fun Context.label(value: String, sp: Float = 15f, color: Int = Color.DKGRAY) = TextView(this).apply {
    text = value
    textSize = sp
    setTextColor(color)
    setPadding(dp(16), dp(6), dp(16), dp(6))
}

fun Context.button(value: String, action: () -> Unit) = Button(this).apply {
    text = value
    setAllCaps(false)
    setOnClickListener { action() }
}

fun View.weighted(): View = apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }

fun Activity.toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

fun Activity.confirm(message: String, yes: String, action: () -> Unit) {
    AlertDialog.Builder(this).setMessage(message)
        .setPositiveButton(yes) { _, _ -> action() }
        .setNegativeButton("Cancel", null).show()
}

fun Activity.choose(title: String, options: List<String>, action: (Int) -> Unit) {
    AlertDialog.Builder(this).setTitle(title).setItems(options.toTypedArray()) { _, i -> action(i) }.show()
}

fun Activity.prompt(title: String, initial: String, hint: String = "", multiline: Boolean = false, action: (String) -> Unit) {
    val input = EditText(this).apply {
        setText(initial)
        this.hint = hint
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            (if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        if (multiline) minLines = 4
        setSelection(text.length)
    }
    AlertDialog.Builder(this).setTitle(title).setView(input)
        .setPositiveButton("OK") { _, _ -> action(input.text.toString()) }
        .setNegativeButton("Cancel", null).show()
}
