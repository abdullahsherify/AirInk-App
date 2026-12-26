package com.abdullahsherify.airink

import android.app.Activity
import android.content.Intent
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.ViewOutlineProvider
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class SplashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        // Warm black with a soft gold glow behind the mark — no blue, no purple.
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(32), dp(56), dp(32), dp(36))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(UiTheme.surfaceRaised, UiTheme.bg, UiTheme.bg)
            )
        }

        val logo = ImageView(this).apply {
            setImageResource(R.drawable.airink_logo)
            contentDescription = "AirInk"
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(38).toFloat())
                }
            }
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(168), dp(168))
        }
        root.addView(logo)

        // Gold hairline with a center diamond, like a flourish divider.
        val divider = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(180), dp(14)).apply {
                topMargin = dp(26)
            }
        }
        divider.addView(View(this).apply {
            background = UiTheme.rounded(UiTheme.border, 1, density)
            layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f)
        })
        divider.addView(View(this).apply {
            background = UiTheme.rounded(UiTheme.gold, 2, density)
            rotation = 45f
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                leftMargin = dp(10); rightMargin = dp(10)
            }
        })
        divider.addView(View(this).apply {
            background = UiTheme.rounded(UiTheme.border, 1, density)
            layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f)
        })
        root.addView(divider)

        val title = TextView(this).apply {
            text = "رسم الهوا"
            textSize = 40f
            setTextColor(UiTheme.cream)
            typeface = UiTheme.arabicBold(this@SplashActivity)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        root.addView(title)

        val latin = TextView(this).apply {
            text = "A I R I N K"
            textSize = 15f
            letterSpacing = 0.35f
            setTextColor(UiTheme.goldLight)
            typeface = UiTheme.serif()
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        root.addView(latin)

        val desc = TextView(this).apply {
            text = "ارسم بصباعك في الهوا قدام الكاميرا\nمن غير ما تلمس الشاشة أبدًا"
            textSize = 17f
            setTextColor(UiTheme.muted)
            typeface = UiTheme.arabic(this@SplashActivity)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.45f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) }
        }
        root.addView(desc)

        // Three quiet feature lines, gold dot + cream text.
        val features = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(28) }
        }
        for (line in listOf(
            "قرّب صباعك من الإبهام وابدأ الرسم",
            "كاميرا خلفية للأوضة وأمامية حواليك",
            "خيط دهب ونور ونار وحبر وطباشير"
        )) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, dp(5))
            }
            row.addView(View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(UiTheme.gold)
                }
                layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply {
                    marginEnd = dp(12)
                }
            })
            row.addView(TextView(this).apply {
                text = line
                textSize = 15.5f
                setTextColor(UiTheme.cream)
                typeface = UiTheme.arabicMedium(this@SplashActivity)
            })
            features.addView(row)
        }
        root.addView(features)

        // One primary action: solid gold, dark text, generous target.
        val start = Button(this).apply {
            text = "ابدأ الرسم"
            textSize = 19f
            isAllCaps = false
            setTextColor(UiTheme.onGold)
            typeface = UiTheme.arabicBold(this@SplashActivity)
            background = UiTheme.rounded(UiTheme.gold, UiTheme.radiusMd, density)
            stateListAnimator = null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(60)
            ).apply { topMargin = dp(36) }
            setOnClickListener {
                try {
                    startActivity(Intent(this@SplashActivity, MainActivity::class.java))
                    finish()
                } catch (_: Throwable) {
                    text = "حصلت مشكلة، دوس تاني"
                }
            }
        }
        root.addView(start)

        val version = TextView(this).apply {
            text = "نسخة ${BuildConfig.VERSION_NAME}"
            textSize = 12.5f
            setTextColor(UiTheme.muted)
            typeface = UiTheme.arabic(this@SplashActivity)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) }
        }
        root.addView(version)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(UiTheme.bg)
            isFillViewport = true
            addView(
                root,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        setContentView(scroll)
    }
}
