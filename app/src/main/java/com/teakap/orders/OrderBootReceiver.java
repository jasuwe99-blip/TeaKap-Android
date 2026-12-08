package com.teakap.orders;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Resume monitoring after a normal reboot/unlock or app update.
 *  Only previously authorized devices can receive order information.
 */
public final class OrderBootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action=intent.getAction();
        if(!Intent.ACTION_BOOT_COMPLETED.equals(action) &&
           !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action))return;
        if(DeviceSession.load(context).optString("token").isEmpty())return;
        try {
            Intent service=new Intent(context,OrderAlarmService.class);
            if(Build.VERSION.SDK_INT>=26)context.startForegroundService(service);
            else context.startService(service);
        } catch(RuntimeException ignored) {
            // OS restrictions may prevent a background start. Opening the app resumes monitoring.
        }
    }
}
