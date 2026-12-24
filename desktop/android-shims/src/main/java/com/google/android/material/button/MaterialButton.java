package com.google.android.material.button;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.widget.Button;

/** Desktop shim for the Material button, whose styles need Android resources: outlined, in the text colour. */
public class MaterialButton extends Button {
    private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);

    public MaterialButton(Context context) {
        this(context, null);
    }

    public MaterialButton(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public MaterialButton(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        float density = getResources().getDisplayMetrics().density;
        setPadding(Math.round(24 * density), Math.round(10 * density), Math.round(24 * density), Math.round(10 * density));
        outline.setStyle(Paint.Style.STROKE);
        outline.setStrokeWidth(density);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float inset = outline.getStrokeWidth() / 2;
        outline.setColor(getCurrentTextColor());
        canvas.drawRoundRect(inset, inset, getWidth() - inset, getHeight() - inset, getHeight() / 2f, getHeight() / 2f, outline);
        super.onDraw(canvas);
    }
}
