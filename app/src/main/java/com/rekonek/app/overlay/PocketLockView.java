package com.rekonek.app.overlay;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rekonek.app.R;

@SuppressLint({"ViewConstructor", "ClickableViewAccessibility"})
public final class PocketLockView extends FrameLayout {
    public interface UnlockListener {
        void onUnlocked();
    }

    private static final long HOLD_DURATION_MS = 3_000L;
    private static final long SWIPE_WINDOW_MS = 6_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final UnlockListener unlockListener;
    private final View content;
    private final TextView networkText;
    private TextView hintText;

    private boolean trackingTwoFingers;
    private boolean awaitingSwipe;
    private float swipeStartY = Float.NaN;

    private final Runnable resetSwipe = this::resetGesture;

    private final Runnable armSwipe = () -> {
        if (!trackingTwoFingers) {
            return;
        }
        awaitingSwipe = true;
        trackingTwoFingers = false;
        swipeStartY = Float.NaN;
        hintText.setText(R.string.pocket_swipe_hint);
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        handler.postDelayed(resetSwipe, SWIPE_WINDOW_MS);
    };

    public PocketLockView(Context context, UnlockListener unlockListener) {
        super(context);
        this.unlockListener = unlockListener;
        setClickable(true);
        setFocusable(true);
        setBackgroundColor(Color.BLACK);
        setKeepScreenOn(true);

        int horizontalPadding = dp(28);
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(horizontalPadding, dp(40), horizontalPadding, dp(36));
        LayoutParams columnParams = new LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT
        );
        addView(column, columnParams);
        content = column;

        View spacerTop = new View(context);
        column.addView(spacerTop, new LinearLayout.LayoutParams(1, 0, 1f));

        TextView mark = text("↻", 42, Color.rgb(138, 180, 248), Typeface.NORMAL);
        column.addView(mark);

        TextView status = text(
                context.getString(R.string.pocket_status),
                11,
                Color.rgb(45, 212, 191),
                Typeface.BOLD
        );
        status.setLetterSpacing(0.14f);
        LinearLayout.LayoutParams statusParams = wrap();
        statusParams.topMargin = dp(16);
        column.addView(status, statusParams);

        TextView title = text(
                context.getString(R.string.pocket_title),
                26,
                Color.rgb(243, 247, 255),
                Typeface.BOLD
        );
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams = wrap();
        titleParams.topMargin = dp(18);
        column.addView(title, titleParams);

        TextView body = text(
                context.getString(R.string.pocket_body),
                14,
                Color.rgb(167, 180, 200),
                Typeface.NORMAL
        );
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(0, 1.18f);
        LinearLayout.LayoutParams bodyParams = wrap();
        bodyParams.topMargin = dp(10);
        column.addView(body, bodyParams);

        networkText = text(
                context.getString(R.string.pocket_network_connected),
                13,
                Color.rgb(45, 212, 191),
                Typeface.BOLD
        );
        LinearLayout.LayoutParams networkParams = wrap();
        networkParams.topMargin = dp(28);
        column.addView(networkText, networkParams);

        View spacerBottom = new View(context);
        column.addView(spacerBottom, new LinearLayout.LayoutParams(1, 0, 1f));

        hintText = text(
                context.getString(R.string.pocket_unlock_hint),
                13,
                Color.rgb(113, 128, 150),
                Typeface.NORMAL
        );
        hintText.setGravity(Gravity.CENTER);
        column.addView(hintText, wrap());
    }

    private TextView text(String value, int sizeSp, int color, int style) {
        TextView textView = new TextView(getContext());
        textView.setText(value);
        textView.setTextSize(sizeSp);
        textView.setTextColor(color);
        textView.setTypeface(Typeface.create("sans-serif", style));
        return textView;
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
    }

    public void setNetworkConnected(boolean connected) {
        networkText.setText(connected
                ? R.string.pocket_network_connected
                : R.string.pocket_network_waiting);
        networkText.setTextColor(connected
                ? Color.rgb(45, 212, 191)
                : Color.rgb(249, 171, 85));
    }

    public void setPocketCovered(boolean covered) {
        content.setVisibility(covered ? INVISIBLE : VISIBLE);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();

        if (awaitingSwipe) {
            if (action == MotionEvent.ACTION_DOWN || Float.isNaN(swipeStartY)) {
                swipeStartY = event.getY(0);
            } else if (action == MotionEvent.ACTION_MOVE && event.getPointerCount() > 0) {
                float requiredDistance = dp(140);
                if (swipeStartY - event.getY(0) >= requiredDistance) {
                    resetGesture();
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                    unlockListener.onUnlocked();
                }
            }
            return true;
        }

        if (action == MotionEvent.ACTION_POINTER_DOWN && event.getPointerCount() >= 2) {
            trackingTwoFingers = true;
            handler.removeCallbacks(armSwipe);
            handler.postDelayed(armSwipe, HOLD_DURATION_MS);
            return true;
        }

        if ((action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL) && trackingTwoFingers) {
            trackingTwoFingers = false;
            handler.removeCallbacks(armSwipe);
        }
        return true;
    }

    private void resetGesture() {
        handler.removeCallbacks(armSwipe);
        handler.removeCallbacks(resetSwipe);
        trackingTwoFingers = false;
        awaitingSwipe = false;
        swipeStartY = Float.NaN;
        hintText.setText(R.string.pocket_unlock_hint);
    }

    public void dispose() {
        handler.removeCallbacksAndMessages(null);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

