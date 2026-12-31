package app.danfeed;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

/** What Android says about an update: it may want a confirmation first. */
public class InstallResult extends BroadcastReceiver {
    @SuppressWarnings("deprecation")
    @Override public void onReceive(Context context, Intent result) {
        Updates updates = ((DanfeedApp) context.getApplicationContext()).getUpdates();
        int status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = result.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else if (status != PackageInstaller.STATUS_SUCCESS) {
            updates.ended(status == PackageInstaller.STATUS_FAILURE_ABORTED ? null : "The update didn’t install: " + result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
        }
    }
}
