package com.shijie.tv.net;

import android.os.Build;
import android.util.Log;

import org.conscrypt.Conscrypt;

import java.security.Provider;
import java.security.Security;

public final class LegacyTlsProvider {
    private static final String TAG = "ShijieTls";

    private LegacyTlsProvider() {}

    public static boolean install() {
        if (Build.VERSION.SDK_INT >= 21) return false;
        try {
            Provider first = Security.getProviders()[0];
            if (Conscrypt.isConscrypt(first)) return true;
            Provider provider = Conscrypt.newProvider();
            return install(provider);
        } catch (Throwable error) {
            Log.w(TAG, "Unable to install Conscrypt TLS provider", error);
            return false;
        }
    }

    static boolean install(Provider provider) {
        Provider existing = Security.getProvider(provider.getName());
        if (existing != null) Security.removeProvider(existing.getName());
        return Security.insertProviderAt(provider, 1) == 1;
    }
}
