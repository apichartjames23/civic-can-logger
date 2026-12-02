package th.civic.canlogger;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/** User-set alert limits and steering key mapping, kept in SharedPreferences (survive engine off / restart). */
public final class Alerts {
    private Alerts() { }

    public static boolean coolOn = true, iatOn = true, trimOn = true, voltOn = true, beep = true;
    public static float coolMax = 105f;
    public static float iatMax = 60f, iatMinSpeed = 30f;
    public static float ltftMax = 10f, stftMax = 15f;
    public static float voltMin = 12.4f, voltMax = 15.0f;

    /** Steering wheel key codes (frame 0x20) for YouTube next / previous; -1 = not set. */
    public static int keyNext = -1, keyPrev = -1;

    private static boolean loaded;

    public static synchronized void load(Context c) {
        SharedPreferences p = c.getSharedPreferences("cfg", Context.MODE_PRIVATE);
        coolOn = p.getBoolean("al_cool_on", true);
        iatOn = p.getBoolean("al_iat_on", true);
        trimOn = p.getBoolean("al_trim_on", true);
        voltOn = p.getBoolean("al_volt_on", true);
        beep = p.getBoolean("al_beep", true);
        coolMax = p.getFloat("al_cool_max", 105f);
        iatMax = p.getFloat("al_iat_max", 60f);
        iatMinSpeed = p.getFloat("al_iat_speed", 30f);
        ltftMax = p.getFloat("al_ltft_max", 10f);
        stftMax = p.getFloat("al_stft_max", 15f);
        voltMin = p.getFloat("al_volt_min", 12.4f);
        voltMax = p.getFloat("al_volt_max", 15.0f);
        keyNext = p.getInt("key_next", -1);
        keyPrev = p.getInt("key_prev", -1);
        loaded = true;
    }

    public static void ensureLoaded(Context c) {
        if (!loaded) load(c);
    }

    public static synchronized void save(Context c) {
        c.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit()
                .putBoolean("al_cool_on", coolOn).putBoolean("al_iat_on", iatOn)
                .putBoolean("al_trim_on", trimOn).putBoolean("al_volt_on", voltOn)
                .putBoolean("al_beep", beep)
                .putFloat("al_cool_max", coolMax).putFloat("al_iat_max", iatMax)
                .putFloat("al_iat_speed", iatMinSpeed).putFloat("al_ltft_max", ltftMax)
                .putFloat("al_stft_max", stftMax).putFloat("al_volt_min", voltMin)
                .putFloat("al_volt_max", voltMax)
                .putInt("key_next", keyNext).putInt("key_prev", keyPrev)
                .apply();
    }

    /** Active alert names for the current values (NaN values are ignored). */
    public static List<String> check(double speed, int rpm, double cool, double iat, double stft, double ltft, double volt) {
        List<String> out = new ArrayList<>();
        if (coolOn && cool > coolMax) out.add(String.format(java.util.Locale.US, "น้ำร้อน %.0f°C", cool));
        if (iatOn && iat > iatMax && speed >= iatMinSpeed) out.add(String.format(java.util.Locale.US, "อากาศเข้า %.0f°C", iat));
        if (trimOn && (Math.abs(ltft) > ltftMax || Math.abs(stft) > stftMax)) out.add("fuel trim ผิดปกติ");
        if (voltOn && rpm > 400 && (volt < voltMin || volt > voltMax)) out.add(String.format(java.util.Locale.US, "ไฟชาร์จ %.1fV", volt));
        return out;
    }
}
