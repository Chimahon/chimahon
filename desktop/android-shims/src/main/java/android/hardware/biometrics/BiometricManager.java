package android.hardware.biometrics;

import android.content.Context;

/**
 * Desktop Android runtime leaf: desktop has no biometric hardware, so
 * authentication is always reported as unavailable.
 */
public class BiometricManager {
    public static final int BIOMETRIC_SUCCESS = 0;
    public static final int BIOMETRIC_ERROR_HW_UNAVAILABLE = 1;
    public static final int BIOMETRIC_ERROR_NONE_ENROLLED = 11;
    public static final int BIOMETRIC_ERROR_NO_HARDWARE = 12;
    public static final int BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED = 15;
    public static final int BIOMETRIC_STATUS_UNKNOWN = -1;
    public static final int BIOMETRIC_ERROR_UNSUPPORTED = -2;

    public static BiometricManager from(Context context) {
        return new BiometricManager();
    }

    public int canAuthenticate() {
        return BIOMETRIC_ERROR_NO_HARDWARE;
    }

    public int canAuthenticate(int authenticators) {
        return BIOMETRIC_ERROR_NO_HARDWARE;
    }

    public Strings getStrings(int authenticators) {
        return new Strings();
    }

    public static class Strings {
        public CharSequence getButtonLabel() { return ""; }
        public CharSequence getPromptMessage() { return ""; }
        public CharSequence getSettingName() { return ""; }
    }
}
