package com.onyx.perfmonitor;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

final class SessionsSwipeCallback extends ItemTouchHelper.Callback {

    private final MainActivity activity;
    private int pinColor;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final int RED = Color.rgb(240, 104, 122);

    SessionsSwipeCallback(MainActivity activity) {
        this.activity = activity;
        labelPaint.setTextSize(activity.dp(13) * 1f);
        labelPaint.setTypeface(Typeface.DEFAULT_BOLD);
    }

    @Override
    public void onSelectedChanged(RecyclerView.ViewHolder holder, int actionState) {
        super.onSelectedChanged(holder, actionState);
        // Resolve the preview once per swipe, including the transition from a pair to a group.
        if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE) {
            pinColor = activity.pins.size() == 0 ? AppColors.accent(activity) : AppColors.compareB(activity);
        }
    }

    @Override
    public int getMovementFlags(RecyclerView rv, RecyclerView.ViewHolder vh) {
        if (!(vh instanceof SessionsAdapter.Holder) || ((SessionsAdapter.Holder) vh).chevron != null)
            return 0;
        return makeMovementFlags(0, ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT);
    }

    @Override
    public boolean onMove(RecyclerView rv, RecyclerView.ViewHolder vh,
                          RecyclerView.ViewHolder target) {
        return false;
    }

    @Override
    public float getSwipeThreshold(RecyclerView.ViewHolder vh) {
        return 0.4f;
    }

    @Override
    public long getAnimationDuration(RecyclerView rv, int type, float dx, float dy) {
        // Only deletion should animate a card out of the list.
        if (type == ItemTouchHelper.ANIMATION_TYPE_SWIPE_SUCCESS && dx < 0) return 0;
        return super.getAnimationDuration(rv, type, dx, dy);
    }

    @Override
    public void onSwiped(RecyclerView.ViewHolder vh, int direction) {
        int pos = vh.getBindingAdapterPosition();
        if (pos == RecyclerView.NO_POSITION) return;

        String name = activity.sessionsAdapter.fileNameAt(pos);
        if (name == null) return;

        if (direction == ItemTouchHelper.RIGHT) {
            activity.sessionsList.performHapticFeedback(
                    android.view.HapticFeedbackConstants.GESTURE_END);
            activity.deleteSessionWithUndo(name);
            return;
        }

        activity.sessionsList.performHapticFeedback(
                android.view.HapticFeedbackConstants.CONFIRM);

        activity.togglePin(name);
    }

    @Override
    public void onChildDraw(Canvas c, RecyclerView rv, RecyclerView.ViewHolder vh,
                            float dX, float dY, int actionState, boolean active) {
        // The helper can draw its final dismissal frame before dispatching onSwiped.
        if (!active && dX < 0 && dX <= -rv.getWidth()) dX = 0;
        View item = vh.itemView;
        boolean minimal = activity.isMinimalUi();
        int radius = activity.dp(minimal ? 6 : activity.isMaterialUi() ? 24 : 14);

        if (dX > 0) {
            // ---- swipe right: red delete strip ----
            fill.setColor(activity.isMaterialUi() ? GlassStyle.mix(AppUiStyle.CONTAINER, RED, .22f)
                    : Color.rgb(58, 27, 34));
            labelPaint.setColor(RED);

            // Paint the full action background underneath the moving card.
            // The card itself masks the covered part, avoiding exposed rounded
            // card corners at the swipe boundary.
            c.drawRoundRect(item.getLeft(), item.getTop(),
                    item.getRight(), item.getBottom(), radius, radius, fill);

            c.save();
            c.clipRect(item.getLeft(), item.getTop(),
                    item.getLeft() + dX, item.getBottom());

            android.graphics.drawable.Drawable icon =
                    activity.getDrawable(R.drawable.ic_delete_outline_x).mutate();
            icon.setTint(RED);

            int size = activity.dp(20);
            int cy = (item.getTop() + item.getBottom()) / 2;
            int ix = item.getLeft() + activity.dp(18);
            icon.setBounds(ix, cy - size / 2, ix + size, cy + size / 2);
            icon.draw(c);

            Paint.FontMetrics fm = labelPaint.getFontMetrics();
            c.drawText("Delete", ix + size + activity.dp(8),
                    cy - (fm.ascent + fm.descent) / 2f, labelPaint);
            c.restore();

        } else if (dX < 0) {
            // ---- swipe left: pin / unpin strip ----
            String name = vh instanceof SessionsAdapter.Holder
                    ? ((SessionsAdapter.Holder) vh).fileName : "";

            boolean pinned = activity.pins.contains(name);
            String label = pinned ? "Unpin" : "Pin";
            int color = minimal ? activity.pageColor() : pinned ? AppUiStyle.MUTED : pinColor;
            fill.setColor(minimal ? (pinned ? AppUiStyle.foreground(activity) : pinColor)
                    : activity.isMaterialUi() ? AppUiStyle.CONTAINER : Color.rgb(25, 33, 45));
            // As with delete, draw the complete background behind the card.
            c.drawRoundRect(item.getLeft(), item.getTop(),
                    item.getRight(), item.getBottom(), radius, radius, fill);
            if (!minimal) {
                fill.setColor(Color.argb(90, Color.red(color), Color.green(color), Color.blue(color)));
                c.drawRoundRect(item.getLeft(), item.getTop(), item.getRight(), item.getBottom(), radius, radius, fill);
            }

            c.save();
            c.clipRect(item.getRight() + dX, item.getTop(),
                    item.getRight(), item.getBottom());

            labelPaint.setColor(color);
            float cy = (item.getTop() + item.getBottom()) / 2f;
            float right = item.getRight() - activity.dp(18);
            float textW = labelPaint.measureText(label);

            Paint.FontMetrics fm = labelPaint.getFontMetrics();
            c.drawText(label, right - textW,
                    cy - (fm.ascent + fm.descent) / 2f, labelPaint);

            c.restore();
        }

        super.onChildDraw(c, rv, vh, dX, dY, actionState, active);
    }
}

