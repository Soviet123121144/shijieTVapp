package com.shijie.tv.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import com.shijie.tv.data.SkinTemplatePreferences;

public class SkinTemplatePreviewView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String template = SkinTemplatePreferences.CINEMA;

    public SkinTemplatePreviewView(Context context) {
        super(context);
    }

    public SkinTemplatePreviewView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SkinTemplatePreviewView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setTemplate(String value) {
        template = SkinTemplatePreferences.normalize(value);
        invalidate();
    }

    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (SkinTemplatePreferences.EDITORIAL.equals(template)) drawEditorial(canvas);
        else if (SkinTemplatePreferences.LIVE.equals(template)) drawLive(canvas);
        else drawCinema(canvas);
    }

    private void drawCinema(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();
        fill(canvas, Color.rgb(8, 9, 12));
        fillRect(canvas, 0, 0, width, dp(28), Color.rgb(19, 23, 33));
        fillRect(canvas, dp(14), dp(10), dp(54), dp(17), Color.rgb(255, 80, 103));
        for (int i = 0; i < 4; i++) {
            fillRect(canvas, dp(82 + i * 36), dp(10), dp(106 + i * 36), dp(17),
                    i == 0 ? Color.WHITE : Color.rgb(88, 95, 110));
        }
        fillRect(canvas, dp(14), dp(43), width - dp(14), height - dp(52), Color.rgb(26, 32, 44));
        fillRect(canvas, dp(14), dp(43), width / 2, height - dp(52), Color.rgb(38, 42, 55));
        fillRect(canvas, dp(28), dp(66), dp(82), dp(73), Color.rgb(255, 80, 103));
        fillRect(canvas, dp(28), dp(86), width / 2 - dp(24), dp(91), Color.rgb(247, 248, 251));
        fillRect(canvas, dp(28), dp(101), width / 2 - dp(48), dp(106), Color.rgb(169, 176, 189));
        for (int i = 0; i < 4; i++) {
            fillRect(canvas, dp(28 + i * 57), height - dp(37), dp(74 + i * 57), height - dp(20),
                    i == 0 ? Color.rgb(255, 80, 103) : Color.rgb(67, 74, 89));
        }
    }

    private void drawEditorial(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();
        fill(canvas, Color.rgb(238, 233, 226));
        fillRect(canvas, 0, 0, width, dp(28), Color.rgb(251, 248, 243));
        fillRect(canvas, dp(14), dp(10), dp(61), dp(17), Color.rgb(207, 75, 67));
        fillRect(canvas, dp(87), dp(9), dp(113), dp(16), Color.rgb(27, 28, 32));
        fillRect(canvas, width / 2 - dp(3), dp(39), width - dp(14), height - dp(45), Color.rgb(197, 188, 177));
        fillRect(canvas, dp(14), dp(48), width / 2 - dp(28), dp(55), Color.rgb(207, 75, 67));
        fillRect(canvas, dp(14), dp(70), width / 2 - dp(58), dp(75), Color.rgb(27, 28, 32));
        fillRect(canvas, dp(14), dp(87), width / 2 - dp(45), dp(92), Color.rgb(101, 101, 106));
        for (int i = 0; i < 4; i++) {
            fillRect(canvas, dp(14 + i * 57), height - dp(30), dp(55 + i * 57), height - dp(14),
                    i == 0 ? Color.rgb(207, 75, 67) : Color.rgb(216, 209, 198));
        }
    }

    private void drawLive(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();
        int border = Color.rgb(38, 53, 60);
        fill(canvas, Color.rgb(12, 17, 23));
        fillRect(canvas, 0, 0, width, dp(28), Color.rgb(17, 26, 33));
        fillRect(canvas, dp(14), dp(10), dp(55), dp(17), Color.rgb(216, 244, 91));
        fillRect(canvas, dp(14), dp(41), dp(87), height - dp(13), Color.rgb(17, 26, 33));
        fillRect(canvas, dp(99), dp(41), width - dp(14), height - dp(13), Color.rgb(17, 26, 33));
        strokeRect(canvas, dp(14), dp(41), dp(87), height - dp(13), border, dp(1));
        strokeRect(canvas, dp(99), dp(41), width - dp(14), height - dp(13), border, dp(1));
        for (int i = 0; i < 3; i++) {
            fillRect(canvas, dp(22), dp(54 + i * 34), dp(80), dp(76 + i * 34),
                    i == 0 ? Color.rgb(216, 244, 91) : Color.rgb(38, 56, 64));
        }
        fillRect(canvas, dp(111), dp(53), width - dp(26), dp(96), Color.rgb(36, 56, 62));
        fillRect(canvas, dp(111), dp(112), width - dp(54), dp(118), Color.rgb(89, 216, 221));
        for (int i = 0; i < 4; i++) {
            fillRect(canvas, dp(111), dp(160 + i * 22), width - dp(34), dp(164 + i * 22),
                    i == 0 ? Color.rgb(216, 244, 91) : border);
        }
    }

    private void fill(Canvas canvas, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
    }

    private void fillRect(Canvas canvas, int left, int top, int right, int bottom, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawRect(left, top, right, bottom, paint);
    }

    private void strokeRect(Canvas canvas, int left, int top, int right, int bottom, int color, int strokeWidth) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(strokeWidth);
        paint.setColor(color);
        canvas.drawRect(new RectF(left, top, right, bottom), paint);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
