package kr.hyuni.callbackup;

import android.content.*;

public final class PauseReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context c, Intent i) {
    Backup.setEnabled(new Vault(c), false);
  }
}
