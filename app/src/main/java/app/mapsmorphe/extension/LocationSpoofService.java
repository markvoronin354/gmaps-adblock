package app.mapsmorphe.extension;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Keeps Maps running while the location is spoofed, so other apps keep getting the spoofed location while Maps is in
 * the background, and shows that it is on, with a button to stop it.
 */
@SuppressWarnings("deprecation")
public final class LocationSpoofService extends Service {
    private static final String CHANNEL = "morphe_location_spoof";
    private static final int ID = 0x4d4c53;
    private static final String ACTION_STOP = "app.mapsmorphe.extension.LOCATION_SPOOF_STOP";

    /** Whether it is running in the foreground, with its notification. */
    static volatile boolean running;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            LocationSpoof.turnOff(getApplicationContext());
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            Notification notification = notification();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            } else {
                startForeground(ID, notification);
            }
            running = true;
        } catch (Throwable t) {
            android.util.Log.w("MapsMorphe", "location spoof: notification", t);
            // Not in the foreground: stop, so Android doesn't wait for it to get there.
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private Notification notification() {
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL, "Location spoof",
                        NotificationManager.IMPORTANCE_LOW);
                channel.setDescription("Shown while Maps spoofs the phone's location");
                manager.createNotificationChannel(channel);
            }
            builder = new Notification.Builder(this, CHANNEL);
        } else {
            builder = new Notification.Builder(this);
        }
        int immutable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, LocationSpoofService.class).setAction(ACTION_STOP),
                immutable | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MorpheSettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                immutable | PendingIntent.FLAG_UPDATE_CURRENT);
        return builder
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("Location is spoofed")
                .setContentText("Every app gets the location Maps sets")
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Stop", stop).build())
                .build();
    }

    @Override
    public void onDestroy() {
        running = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
