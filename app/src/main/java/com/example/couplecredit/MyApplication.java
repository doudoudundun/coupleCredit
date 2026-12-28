package com.example.couplecredit;

import android.app.Application;
import android.util.Log;

import com.example.couplecredit.utils.NotificationHelper;
import com.example.couplecredit.utils.ThemeManager;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.utils.VaultSecurityManager;
import com.example.couplecredit.widget.liquid.LiquidWindowStyler;

public class MyApplication extends Application {
    private static final String TAG = "MyApplication";

    @Override
    public void onCreate() {
        super.onCreate();
        ThemeManager.applySavedTheme(this);
        LiquidWindowStyler.install(this);
        VaultSecurityManager.install(this);
        NotificationHelper.createNotificationChannel(this);
        initFcmToken();
    }

    private void initFcmToken() {
        if (!UserInfoManager.isUserLoggedIn(this)) return;
        try {
            com.google.firebase.messaging.FirebaseMessaging.getInstance().getToken()
                    .addOnCompleteListener(task -> {
                        if (task.isSuccessful() && task.getResult() != null) {
                            Log.d(TAG, "FCM token obtained successfully");
                            NotificationHelper.registerFcmToken(this, task.getResult());
                        } else {
                            Exception ex = task.getException();
                            Log.e(TAG, "FCM token failed: " + (ex != null ? ex.getMessage() : "null"));
                        }
                    });
        } catch (Exception e) {
            Log.e(TAG, "Firebase init failed: " + e.getMessage());
        }
    }
}
