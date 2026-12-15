package com.example.couplecredit.featurehub;

import android.content.Context;

import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.UserInfoManager;

public final class AndroidLayoutIdentity {
    private AndroidLayoutIdentity() {
    }

    public static LayoutIdentity current(Context context) {
        String server = ApiConfigManager.getBaseUrl(context);
        if (UserInfoManager.isUserLoggedIn(context)) {
            int userId = UserInfoManager.getCurrentUserId(context);
            if (userId > 0) return LayoutIdentity.forAccount(server, userId);
        }
        return LayoutIdentity.guest(server);
    }
}
