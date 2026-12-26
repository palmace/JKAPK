package com.palmace.hiai

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.util.AttributeSet
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ScrollView

class NoBarScrollView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = 0
) : ScrollView(context, attrs, defStyle) {
    init {
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        isScrollbarFadingEnabled = false
        verticalScrollbarThumbDrawable = ColorDrawable(Color.TRANSPARENT)
        horizontalScrollbarThumbDrawable = ColorDrawable(Color.TRANSPARENT)
        verticalScrollbarTrackDrawable = ColorDrawable(Color.TRANSPARENT)
        horizontalScrollbarTrackDrawable = ColorDrawable(Color.TRANSPARENT)
    }
    override fun awakenScrollBars(): Boolean = false
    override fun awakenScrollBars(startDelay: Int): Boolean = false
    override fun awakenScrollBars(startDelay: Int, invalidate: Boolean): Boolean = false
}

class NoBarHorizontalScrollView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = 0
) : HorizontalScrollView(context, attrs, defStyle) {
    init {
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        isScrollbarFadingEnabled = false
        verticalScrollbarThumbDrawable = ColorDrawable(Color.TRANSPARENT)
        horizontalScrollbarThumbDrawable = ColorDrawable(Color.TRANSPARENT)
        verticalScrollbarTrackDrawable = ColorDrawable(Color.TRANSPARENT)
        horizontalScrollbarTrackDrawable = ColorDrawable(Color.TRANSPARENT)
    }
    override fun awakenScrollBars(): Boolean = false
    override fun awakenScrollBars(startDelay: Int): Boolean = false
    override fun awakenScrollBars(startDelay: Int, invalidate: Boolean): Boolean = false
}

class NoBarEditText @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = 0
) : EditText(context, attrs, defStyle) {
    init {
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        isScrollbarFadingEnabled = false
        verticalScrollbarThumbDrawable = ColorDrawable(Color.TRANSPARENT)
        horizontalScrollbarThumbDrawable = ColorDrawable(Color.TRANSPARENT)
        verticalScrollbarTrackDrawable = ColorDrawable(Color.TRANSPARENT)
        horizontalScrollbarTrackDrawable = ColorDrawable(Color.TRANSPARENT)
    }
    override fun awakenScrollBars(): Boolean = false
    override fun awakenScrollBars(startDelay: Int): Boolean = false
    override fun awakenScrollBars(startDelay: Int, invalidate: Boolean): Boolean = false
}
