package com.imran.avgspeed;

import android.content.Context;
import android.content.Intent;

import androidx.annotation.NonNull;
import androidx.car.app.CarAppService;
import androidx.car.app.Screen;
import androidx.car.app.Session;
import androidx.car.app.SessionInfo;
import androidx.car.app.validation.HostValidator;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

public class AvgSpeedCarAppService extends CarAppService {

    @NonNull
    @Override
    public HostValidator createHostValidator() {
        // Personal sideloaded app: accept any Android Auto host.
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR;
    }

    @NonNull
    @Override
    public Session onCreateSession(@NonNull SessionInfo sessionInfo) {
        final Context appContext = getApplicationContext();
        Session session = new Session() {
            @NonNull
            @Override
            public Screen onCreateScreen(@NonNull Intent intent) {
                return new AvgSpeedScreen(getCarContext());
            }
        };
        session.getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override
            public void onCreate(@NonNull LifecycleOwner owner) {
                SpeedTracker tracker = SpeedTracker.get(appContext);
                tracker.onCarConnected();
                // Opening Avg Speed on the car screen starts tracking, so the whole
                // journey is logged even before the first Start.
                tracker.startService(appContext);
            }

            @Override
            public void onDestroy(@NonNull LifecycleOwner owner) {
                SpeedTracker.get(appContext).onCarDisconnected();
            }
        });
        return session;
    }
}
