package app.synctube.lan;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class SyncTubeViews {
    private final Context context;

    SyncTubeViews(Context context) {
        this.context = context;
    }

    int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    int color(int resource) {
        return context.getColor(resource);
    }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    LinearLayout row() {
        LinearLayout layout = new LinearLayout(context);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    void add(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(top);
        parent.addView(child, params);
    }

    TextView text(CharSequence label, int size, int colorResource, boolean bold) {
        TextView view = new TextView(context);
        view.setText(label);
        view.setTextSize(size);
        view.setTextColor(color(colorResource));
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    ImageView icon(int resource) {
        ImageView view = new ImageView(context);
        view.setImageResource(resource);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    void header(LinearLayout root) {
        LinearLayout bar = row();
        bar.setPadding(dp(20), 0, dp(20), 0);
        bar.setMinimumHeight(dp(56));
        bar.addView(icon(R.drawable.ic_waveform), new LinearLayout.LayoutParams(dp(24), dp(24)));
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textParams.setMarginStart(dp(10));
        bar.addView(text("SyncTube", 19, R.color.app_text, true), textParams);
        root.addView(bar);
        View rule = new View(context);
        rule.setBackgroundColor(color(R.color.app_border));
        LinearLayout.LayoutParams ruleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        ruleParams.setMarginStart(dp(20));
        ruleParams.setMarginEnd(dp(20));
        root.addView(rule, ruleParams);
    }

    LinearLayout page(LinearLayout root) {
        header(root);
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        LinearLayout content = column();
        content.setPadding(dp(20), dp(24), dp(20), dp(24));
        scroll.addView(content);
        return content;
    }

    GradientDrawable surface(int fill, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(12));
        shape.setColor(color(fill));
        if (stroke != 0) shape.setStroke(dp(1), color(stroke));
        return shape;
    }

    private RippleDrawable pressable(int fill, int stroke) {
        return new RippleDrawable(ColorStateList.valueOf(0x24FFFFFF), surface(fill, stroke), null);
    }

    Button action(String label, boolean primary) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(16);
        button.setStateListAnimator(null);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(color(primary ? R.color.app_accent_text : R.color.app_text));
        button.setMinHeight(dp(52));
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setBackground(primary ? pressable(R.color.app_accent, 0)
                : pressable(R.color.app_background, R.color.app_border));
        return button;
    }

    ImageButton refresh() {
        ImageButton button = new ImageButton(context);
        button.setImageResource(R.drawable.ic_refresh);
        button.setBackground(pressable(R.color.app_surface, 0));
        button.setContentDescription("Refresh nearby laptops");
        return button;
    }

    LinearLayout laptopCard(String title, TextView subtitle, Runnable onClick) {
        LinearLayout card = row();
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setMinimumHeight(dp(72));
        card.setBackground(onClick == null ? surface(R.color.app_surface, 0)
                : pressable(R.color.app_surface, 0));
        card.addView(icon(R.drawable.ic_laptop), new LinearLayout.LayoutParams(dp(29), dp(29)));
        LinearLayout labels = column();
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        labelParams.setMarginStart(dp(14));
        card.addView(labels, labelParams);
        TextView name = text(title, 17, R.color.app_text, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        add(labels, name, 0);
        add(labels, subtitle, 3);
        if (onClick != null) {
            TextView arrow = text("›", 28, R.color.app_accent, false);
            arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            card.addView(arrow);
            card.setOnClickListener(view -> onClick.run());
            card.setFocusable(true);
        }
        return card;
    }
}
