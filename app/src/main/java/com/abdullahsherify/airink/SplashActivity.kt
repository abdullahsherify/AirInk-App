package com.abdullahsherify.airink

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

class SplashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(48), dp(32), dp(48))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(19, 27, 69), Color.rgb(5, 7, 15))
            )
        }

        val logo = ImageView(this).apply {
            setImageResource(R.drawable.airink_logo)
            layoutParams = LinearLayout.LayoutParams(dp(190), dp(190))
        }
        val title = TextView(this).apply {
            text = "AirInk"
            textSize = 46f
            setTextColor(Color.WHITE)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "رسم الهوا"
            textSize = 24f
            setTextColor(Color.rgb(103, 232, 249))
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(14))
        }
        val desc = TextView(this).apply {
            text = "ارسم بصباعك في الهوا قدام الكاميرا\nمن غير ما تلمس الشاشة\nقرّب صباعك من الإبهام وابدأ الرسم"
            textSize = 16f
            setTextColor(Color.rgb(203, 213, 225))
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.35f)
        }
        val start = Button(this).apply {
            text = "ابدأ الرسم"
            textSize = 18f
            setTextColor(Color.rgb(4, 20, 28))
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.rgb(34, 211, 238), Color.rgb(167, 139, 250))
            ).apply { cornerRadius = dp(28).toFloat() }
            layoutParams = LinearLayout.LayoutParams(dp(230), dp(58)).apply {
                topMargin = dp(34)
            }
            setOnClickListener {
                startActivity(Intent(this@SplashActivity, MainActivity::class.java))
                finish()
            }
        }
        val version = TextView(this).apply {
            text = "نسخة ${BuildConfig.VERSION_NAME}"
            textSize = 12f
            setTextColor(Color.rgb(100, 116, 139))
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, 0)
        }

        root.addView(logo)
        root.addView(title)
        root.addView(subtitle)
        root.addView(desc)
        root.addView(start)
        root.addView(version)
        setContentView(root)
    }
}
