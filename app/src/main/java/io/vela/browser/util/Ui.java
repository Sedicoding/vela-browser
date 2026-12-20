package io.vela.browser.util;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.AttrRes;
import androidx.annotation.DrawableRes;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import io.vela.browser.R;

/** Small view/theme helpers. Keeps programmatic UI consistent with the XML theme attrs. */
public final class Ui {

    private Ui() {
    }

    public static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public static int attrColor(Context context, @AttrRes int attr) {
        TypedValue value = new TypedValue();
        if (!context.getTheme().resolveAttribute(attr, value, true)) return 0;
        if (value.resourceId != 0) return ContextCompat.getColor(context, value.resourceId);
        return value.data;
    }

    public static Drawable tinted(Context context, @DrawableRes int drawable, @AttrRes int colorAttr) {
        Drawable d = ContextCompat.getDrawable(context, drawable);
        if (d == null) return null;
        d = d.mutate();
        DrawableCompat.setTint(d, attrColor(context, colorAttr));
        return d;
    }

    public static GradientDrawable rounded(int fillColor, float radiusDp, Context context) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(fillColor);
        drawable.setCornerRadius(dp(context, radiusDp));
        return drawable;
    }

    public static TextView chip(Context context, String text, boolean selected) {
        TextView chip = new TextView(context);
        chip.setText(text);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8));
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setBackgroundResource(selected ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
        chip.setTextColor(attrColor(context, selected ? R.attr.velaOnAccent : R.attr.velaText));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(context, 8));
        chip.setLayoutParams(lp);
        return chip;
    }

    public static void setChipSelected(TextView chip, boolean selected) {
        Context context = chip.getContext();
        chip.setBackgroundResource(selected ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
        chip.setTextColor(attrColor(context, selected ? R.attr.velaOnAccent : R.attr.velaText));
    }

    public static TextView textButton(Context context, String text, boolean primary) {
        TextView button = new TextView(context);
        button.setText(text);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8));
        button.setBackgroundResource(primary ? R.drawable.bg_button_primary : R.drawable.bg_button_tonal);
        button.setTextColor(attrColor(context, primary ? R.attr.velaOnAccent : R.attr.velaText));
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    public static void toast(Context context, String message) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
    }

    /**
     * Applies system-bar and cutout insets as padding on a view. Call once per view, after
     * its XML padding has been set.
     */
    public static void applyInsets(final View view, final boolean applyTop, final boolean applyBottom) {
        if (view == null) return;
        final int baseLeft = view.getPaddingLeft();
        final int baseTop = view.getPaddingTop();
        final int baseRight = view.getPaddingRight();
        final int baseBottom = view.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(view, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(baseLeft + insets.left, baseTop + (applyTop ? insets.top : 0),
                    baseRight + insets.right, baseBottom + (applyBottom ? insets.bottom : 0));
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(view);
    }

    public static void applyInsetsToTwo(final View top, final View bottom) {
        applyInsets(top, true, false);
        applyInsets(bottom, false, true);
    }

    /**
     * Like applyInsets(bottom=true), but also lifts the view above the soft keyboard.
     * Used by the browser's bottom bar so the page area shrinks above the IME.
     */
    public static void applyInsetsWithIme(final View view) {
        if (view == null) return;
        final int baseLeft = view.getPaddingLeft();
        final int baseTop = view.getPaddingTop();
        final int baseRight = view.getPaddingRight();
        final int baseBottom = view.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(view, (v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(baseLeft + bars.left, baseTop, baseRight + bars.right,
                    baseBottom + Math.max(bars.bottom, ime.bottom));
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(view);
    }

    /** Shows an in-page style message for a short time using a Toast, or throws if context is gone. */
    public static void toastOnUi(Activity activity, String message) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }

    /** Resolves a dimension from resources safely. */
    public static float dimen(Context context, int resId) {
        try {
            return context.getResources().getDimension(resId);
        } catch (Resources.NotFoundException e) {
            return 0;
        }
    }
}
