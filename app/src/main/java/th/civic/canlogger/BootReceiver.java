package th.civic.canlogger;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Starts recording in the background when the head unit boots, without opening the app. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        try {
            Alerts.load(c);
            LoggerService.startWithSavedSettings(c);
        } catch (RuntimeException ignored) {
            // the system may refuse a background start; the app then starts when opened
        }
    }
}
