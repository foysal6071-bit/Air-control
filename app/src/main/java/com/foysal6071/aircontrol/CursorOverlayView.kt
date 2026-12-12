package com.foysal6071.aircontrol

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Color
import android.view.View

class CursorOverlayView(context: Context) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 3.2f }
    private val clickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAA42A5F5.toInt(); style = Paint.Style.STROKE; strokeWidth = 3f }
    private var cursorX = 0f
    private var cursorY = 0f
    private var fist = false

    fun updateCursor(x: Float, y: Float, isFist: Boolean) {
        cursorX = x
        cursorY = y
        fist = isFist
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (fist) canvas.drawCircle(cursorX + 8f, cursorY + 8f, 24f, clickPaint)
        val path = Path().apply {
            moveTo(cursorX, cursorY)
            lineTo(cursorX + 2f, cursorY + 34f)
            lineTo(cursorX + 11f, cursorY + 25f)
            lineTo(cursorX + 20f, cursorY + 43f)
            lineTo(cursorX + 27f, cursorY + 39f)
            lineTo(cursorX + 18f, cursorY + 21f)
            lineTo(cursorX + 31f, cursorY + 20f)
            close()
        }
        canvas.drawPath(path, fill)
        canvas.drawPath(path, outline)
    }
}
