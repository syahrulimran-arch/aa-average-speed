package com.imran.avgspeed;

import android.Manifest;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;

import androidx.annotation.NonNull;
import androidx.car.app.CarContext;
import androidx.car.app.CarToast;
import androidx.car.app.Screen;
import androidx.car.app.model.Action;
import androidx.car.app.model.CarColor;
import androidx.car.app.model.ForegroundCarColorSpan;
import androidx.car.app.model.MessageTemplate;
import androidx.car.app.model.Pane;
import androidx.car.app.model.PaneTemplate;
import androidx.car.app.model.Row;
import androidx.car.app.model.Template;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import java.util.Arrays;

/** The car screen: segment average, current speed, distance and time, Start and Limit. */
public class AvgSpeedScreen extends Screen implements DefaultLifecycleObserver {

    private static final long REFRESH_MS = 1_000;

    private final SpeedTracker tracker;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            invalidate();
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    public AvgSpeedScreen(@NonNull CarContext carContext) {
        super(carContext);
        tracker = SpeedTracker.get(carContext);
        getLifecycle().addObserver(this);
    }

    @Override
    public void onStart(@NonNull LifecycleOwner owner) {
        tracker.acquire("car");
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, REFRESH_MS);
    }

    @Override
    public void onStop(@NonNull LifecycleOwner owner) {
        handler.removeCallbacks(tick);
        tracker.release("car");
    }

    @NonNull
    @Override
    public Template onGetTemplate() {
        if (!tracker.hasPermission()) {
            return permissionTemplate();
        }
        try {
            return paneTemplate(true);
        } catch (RuntimeException e) {
            // Some hosts or library versions reject coloured text; show it plain.
            return paneTemplate(false);
        }
    }

    private Template paneTemplate(boolean useColor) {
        Readout r = Readout.of(tracker);

        Row.Builder avgRow = new Row.Builder()
                .setTitle(r.avgLine)
                .addText(colored(r.statusLine, colorFor(r.status), useColor));

        Row.Builder nowRow = new Row.Builder().setTitle(r.nowLine);
        if (!r.bufferLine.isEmpty()) {
            nowRow.addText(colored(r.bufferLine, colorFor(r.status), useColor));
        }

        Row.Builder distRow = new Row.Builder()
                .setTitle(r.distLine)
                .addText(r.noteLine);

        Action startAction = new Action.Builder()
                .setTitle(tracker.isRunning() ? "Reset" : "Start")
                .setOnClickListener(() -> {
                    tracker.startSegment(getCarContext());
                    invalidate();
                })
                .build();

        Action limitAction = new Action.Builder()
                .setTitle("Limit " + tracker.getLimitKmh())
                .setOnClickListener(() -> {
                    tracker.cycleLimit();
                    invalidate();
                })
                .build();

        Pane pane = new Pane.Builder()
                .addRow(avgRow.build())
                .addRow(nowRow.build())
                .addRow(distRow.build())
                .addAction(startAction)
                .addAction(limitAction)
                .build();

        return new PaneTemplate.Builder(pane)
                .setTitle("Avg Speed")
                .setHeaderAction(Action.APP_ICON)
                .build();
    }

    private Template permissionTemplate() {
        Action allow = new Action.Builder()
                .setTitle("Allow on phone")
                .setOnClickListener(this::requestLocation)
                .build();
        return new MessageTemplate.Builder(
                "Avg Speed needs location access to measure your speed. "
                        + "Tap Allow on phone, or open Avg Speed on your phone once.")
                .setTitle("Avg Speed")
                .setHeaderAction(Action.APP_ICON)
                .addAction(allow)
                .build();
    }

    private void requestLocation() {
        try {
            getCarContext().requestPermissions(
                    Arrays.asList(Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION),
                    (granted, rejected) -> {
                        tracker.onPermissionChanged();
                        invalidate();
                    });
        } catch (RuntimeException e) {
            CarToast.makeText(getCarContext(), "Open Avg Speed on your phone",
                    CarToast.LENGTH_LONG).show();
        }
    }

    private static CarColor colorFor(SpeedTracker.Status status) {
        switch (status) {
            case OVER:
                return CarColor.RED;
            case NEAR:
                return CarColor.YELLOW;
            case OK:
                return CarColor.GREEN;
            default:
                return CarColor.DEFAULT;
        }
    }

    private static CharSequence colored(String text, CarColor color, boolean useColor) {
        if (!useColor || color == CarColor.DEFAULT) {
            return text;
        }
        SpannableString s = new SpannableString(text);
        s.setSpan(ForegroundCarColorSpan.create(color), 0, text.length(),
                Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
        return s;
    }
}
