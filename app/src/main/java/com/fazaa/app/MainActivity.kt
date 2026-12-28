package com.fazaa.app

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import android.view.Gravity
import android.graphics.Color

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = TextView(this)
        text.text = "فزعة\nجاهزة"
        text.textSize = 40f
        text.gravity = Gravity.CENTER
        text.setTextColor(Color.BLACK)
        setContentView(text)
    }
}
