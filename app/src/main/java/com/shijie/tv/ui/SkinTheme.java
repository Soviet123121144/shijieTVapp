package com.shijie.tv.ui;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;

import com.shijie.tv.R;
import com.shijie.tv.data.SkinTemplatePreferences;

public final class SkinTheme {
    private static final int ROLE_PRIMARY = 1;
    private static final int ROLE_SECONDARY = 2;
    private static final int ROLE_QUIET = 3;
    private static final int ROLE_ACCENT = 4;
    private static final int ROLE_SUCCESS = 5;
    private static final int ROLE_WARNING = 6;

    private SkinTheme() {
    }

    public static void apply(Activity activity, String template) {
        float density = activity.getResources().getDisplayMetrics().density;
        View content = activity.findViewById(android.R.id.content);
        if (content != null) apply(content, themeFor(template, density), false);
    }

    private static void apply(View view, Theme theme, boolean contentChild) {
        int id = view.getId();
        if (id == R.id.top_navigation) {
            view.setBackgroundColor(theme.topbar);
        } else if (id == R.id.content_container || contentChild || view instanceof ScrollView) {
            view.setBackgroundColor(theme.background);
        }

        if (view instanceof TextView) applyText((TextView) view, theme, id);
        if (isPosterCard(view)) {
            view.setBackground(shape(theme.surface, theme.border, theme.radius));
        } else if (isAction(view)) {
            applyActionBackground(view, theme, id);
        }

        if (view instanceof ViewGroup) {
            boolean childOfContent = id == R.id.content_container;
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                apply(group.getChildAt(i), theme, childOfContent);
            }
        }
    }

    private static void applyText(TextView view, Theme theme, int id) {
        if (isNavigation(id)) {
            view.setTextColor(new ColorStateList(
                    new int[][]{
                            new int[]{android.R.attr.state_focused},
                            new int[]{android.R.attr.state_selected},
                            new int[]{}
                    },
                    new int[]{theme.focus, theme.text, theme.secondary}
            ));
            return;
        }

        int role = textRole(view.getCurrentTextColor());
        if (role == ROLE_PRIMARY) view.setTextColor(theme.text);
        else if (role == ROLE_SECONDARY) view.setTextColor(theme.secondary);
        else if (role == ROLE_QUIET) view.setTextColor(theme.quiet);
        else if (role == ROLE_ACCENT) view.setTextColor(theme.accent);
        else if (role == ROLE_SUCCESS) view.setTextColor(theme.success);
        else if (role == ROLE_WARNING) view.setTextColor(theme.warning);

        if (id == R.id.header_clock) view.setTextColor(theme.text);
        if (id == R.id.source_status) view.setTextColor(theme.success);
    }

    private static void applyActionBackground(View view, Theme theme, int id) {
        boolean navigation = isNavigation(id);
        boolean button = view instanceof Button;
        boolean danger = isDanger(view, id);
        boolean primaryButton = button && isPrimaryButton((Button) view);
        view.setBackground(actionSelector(theme, navigation, button, primaryButton, danger));

        if (button) {
            ((Button) view).setTextColor(primaryButton ? theme.buttonText : theme.text);
        }
    }

    private static StateListDrawable actionSelector(Theme theme, boolean navigation,
                                                     boolean button, boolean primaryButton,
                                                     boolean danger) {
        StateListDrawable selector = new StateListDrawable();
        if (navigation) {
            selector.addState(new int[]{android.R.attr.state_focused},
                    shape(theme.accent, theme.focus, theme.radius));
            selector.addState(new int[]{android.R.attr.state_selected},
                    shape(theme.surfaceStrong, theme.border, theme.radius));
            selector.addState(new int[]{android.R.attr.state_pressed},
                    shape(theme.surfaceStrong, theme.border, theme.radius));
            selector.addState(new int[]{}, shape(Color.TRANSPARENT, Color.TRANSPARENT, theme.radius));
            return selector;
        }

        int normalFill = danger ? theme.danger : (primaryButton ? theme.accent : theme.surface);
        int normalStroke = danger ? theme.dangerBorder : (primaryButton ? theme.accent : theme.border);
        int activeFill = primaryButton ? theme.accent : theme.surfaceStrong;
        int activeStroke = primaryButton ? theme.focus : theme.accent;
        selector.addState(new int[]{android.R.attr.state_focused},
                shape(activeFill, activeStroke, button ? theme.buttonRadius : theme.radius));
        selector.addState(new int[]{android.R.attr.state_selected},
                shape(theme.surfaceStrong, theme.accent, theme.radius));
        selector.addState(new int[]{android.R.attr.state_pressed},
                shape(activeFill, activeStroke, button ? theme.buttonRadius : theme.radius));
        selector.addState(new int[]{}, shape(normalFill, normalStroke, button ? theme.buttonRadius : theme.radius));
        return selector;
    }

    private static GradientDrawable shape(int fill, int stroke, float radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(radius);
        drawable.setStroke(stroke == Color.TRANSPARENT ? 0 : 2, stroke);
        return drawable;
    }

    private static boolean isAction(View view) {
        if (view instanceof Button || isNavigation(view.getId())) return true;
        return (view.isClickable() || view.isFocusable()) && view.getBackground() != null;
    }

    private static boolean isPosterCard(View view) {
        if (!(view instanceof ViewGroup)) return false;
        View image = view.findViewById(R.id.poster_image);
        if (image == null || !(image.getParent() instanceof ViewGroup)) return false;
        return ((ViewGroup) image.getParent()).getParent() == view;
    }

    private static boolean isNavigation(int id) {
        return id == R.id.nav_home || id == R.id.nav_search || id == R.id.nav_category
                || id == R.id.nav_live || id == R.id.nav_favorites || id == R.id.nav_history
                || id == R.id.nav_settings;
    }

    private static boolean isDanger(View view, int id) {
        if (id == R.id.delete_source || id == R.id.delete_live_source || id == R.id.clear_app_cache) {
            return true;
        }
        if (view instanceof TextView) {
            String text = ((TextView) view).getText().toString();
            return text.contains("删除") || text.contains("清空");
        }
        return false;
    }

    private static boolean isPrimaryButton(Button button) {
        String text = button.getText().toString();
        return !(text.contains("返回") || text.contains("取消") || text.contains("关闭"));
    }

    private static int textRole(int color) {
        int rgb = color & 0x00FFFFFF;
        if (rgb == 0xF7F7F8 || rgb == 0xF7F8FB || rgb == 0xF5F7F8 || rgb == 0x1B1C20) return ROLE_PRIMARY;
        if (rgb == 0xB5B5BD || rgb == 0xA9B0BD || rgb == 0xAEBAC0 || rgb == 0x65656A) return ROLE_SECONDARY;
        if (rgb == 0x777781 || rgb == 0x687080 || rgb == 0x73838A || rgb == 0x87827C) return ROLE_QUIET;
        if (rgb == 0xFF4D61 || rgb == 0xFF5067 || rgb == 0xCF4B43 || rgb == 0xD8F45B) return ROLE_ACCENT;
        if (rgb == 0x42D392) return ROLE_SUCCESS;
        if (rgb == 0xF1B84B) return ROLE_WARNING;
        return 0;
    }

    private static Theme themeFor(String template, float density) {
        String normalized = SkinTemplatePreferences.normalize(template);
        if (SkinTemplatePreferences.EDITORIAL.equals(normalized)) {
            return new Theme("#EEE9E2", "#FBF8F3", "#FBF8F3", "#D9D0C5", "#E1D9CF",
                    "#1B1C20", "#65656A", "#87827C", "#CF4B43", "#C8BFB4", "#17181A",
                    "#2B9B6A", "#A56B28", "#E8C4BE", "#B85C54", "#FFFFFF", 16, 14, density);
        }
        if (SkinTemplatePreferences.LIVE.equals(normalized)) {
            return new Theme("#0C1117", "#111A21", "#111A21", "#1A2931", "#263840",
                    "#F5F7F8", "#AEBAC0", "#73838A", "#D8F45B", "#26353C", "#D8F45B",
                    "#59D8DD", "#D8F45B", "#52313A", "#8D4A57", "#0C1117", 16, 14, density);
        }
        return new Theme("#070708", "#070708", "#111113", "#1B1B1F", "#25252B",
                "#F7F7F8", "#B5B5BD", "#777781", "#FF4D61", "#2A2A2F", "#FFFFFF",
                "#42D392", "#F1B84B", "#2A1A1F", "#D92C45", "#FFFFFF", 16, 14, density);
    }

    private static final class Theme {
        final int background;
        final int topbar;
        final int surface;
        final int surfaceStrong;
        final int surfaceSoft;
        final int text;
        final int secondary;
        final int quiet;
        final int accent;
        final int border;
        final int focus;
        final int success;
        final int warning;
        final int danger;
        final int dangerBorder;
        final int buttonText;
        final float radius;
        final float buttonRadius;

        Theme(String background, String topbar, String surface, String surfaceStrong, String surfaceSoft,
              String text, String secondary, String quiet, String accent, String border, String focus,
              String success, String warning, String danger, String dangerBorder, String buttonText,
              float radius, float buttonRadius, float density) {
            this.background = Color.parseColor(background);
            this.topbar = Color.parseColor(topbar);
            this.surface = Color.parseColor(surface);
            this.surfaceStrong = Color.parseColor(surfaceStrong);
            this.surfaceSoft = Color.parseColor(surfaceSoft);
            this.text = Color.parseColor(text);
            this.secondary = Color.parseColor(secondary);
            this.quiet = Color.parseColor(quiet);
            this.accent = Color.parseColor(accent);
            this.border = Color.parseColor(border);
            this.focus = Color.parseColor(focus);
            this.success = Color.parseColor(success);
            this.warning = Color.parseColor(warning);
            this.danger = Color.parseColor(danger);
            this.dangerBorder = Color.parseColor(dangerBorder);
            this.buttonText = Color.parseColor(buttonText);
            this.radius = radius * density;
            this.buttonRadius = buttonRadius * density;
        }
    }
}
