package com.forgeframe.vantafiles;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** Gets the answer from Android after an install: asks the user to confirm, then reports success or the exact reason it failed. */
public final class InstallResultReceiver extends BroadcastReceiver {
    static final String ACTION = "com.forgeframe.vantafiles.INSTALL_RESULT";

    @Override
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(confirm);
            }
            return;
        }
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        String pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME);
        MainActivity main = MainActivity.current();
        if (main != null) {
            main.onInstallFinished(status == PackageInstaller.STATUS_SUCCESS, status, message, pkg);
        } else {
            Toast.makeText(context, status == PackageInstaller.STATUS_SUCCESS ? "Installed" : "Install failed: " + message, Toast.LENGTH_LONG).show();
        }
    }
}
