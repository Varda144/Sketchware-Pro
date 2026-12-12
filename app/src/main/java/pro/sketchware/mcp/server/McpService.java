package pro.sketchware.mcp.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import pro.sketchware.R;
import pro.sketchware.activities.settings.SettingsActivity;

/**
 * Foreground service that keeps the embedded MCP server alive while it is
 * enabled. The server itself is owned by {@link McpServerController}; this
 * service only controls its lifecycle and shows the ongoing notification.
 */
public class McpService extends Service {

    public static final String ACTION_START = "pro.sketchware.mcp.action.START";
    public static final String ACTION_STOP = "pro.sketchware.mcp.action.STOP";

    private static final String CHANNEL_ID = "mcp_server_channel";
    private static final int NOTIFICATION_ID = 0x4D4350;

    /** Starts (or re-notifies) the foreground service that hosts the MCP server. */
    public static void start(Context context) {
        stopRequested = false;
        Intent intent = new Intent(context, McpService.class);
        intent.setAction(ACTION_START);
        ContextCompat.startForegroundService(context, intent);
    }

    /** Stops the foreground service. The server is stopped by its onStartCommand handler. */
    public static void stop(Context context) {
        stopRequested = true;
        context.stopService(new Intent(context, McpService.class));
    }

    /**
     * Shared across instances: a stop can race with the background thread that
     * starts the server, so the thread re-checks this flag after binding.
     */
    private static volatile boolean stopRequested;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private NotificationManager notificationManager;

    @Override
    public void onCreate() {
        super.onCreate();
        notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();

        if (ACTION_STOP.equals(action)) {
            stopRequested = true;
            McpServerController.get().stop();
            McpConfig.get(this).setEnabled(false);
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        stopRequested = false;
        // Android requires the foreground notification within a few seconds of the
        // service starting, so post it before doing any server work.
        startForeground(NOTIFICATION_ID,
                buildNotification(getString(R.string.mcp_notification_starting)));

        // Binding the server socket is a network operation, so it must not run on
        // the main thread.
        Context appContext = getApplicationContext();
        new Thread(() -> startServer(appContext), "mcp-service-start").start();
        return START_STICKY;
    }

    private void startServer(Context appContext) {
        String statusText;
        try {
            McpServerController.get().start(appContext);
            if (stopRequested) {
                McpServerController.get().stop();
                return;
            }
            statusText = getString(R.string.mcp_notification_listening,
                    McpConfig.get(appContext).getPort());
        } catch (Throwable throwable) {
            String message = throwable.getMessage();
            if (message == null || message.isEmpty()) {
                message = throwable.getClass().getSimpleName();
            }
            McpLog.add("ERROR", "MCP service failed to start: " + message);
            McpConfig.get(appContext).setLastError(message);
            statusText = getString(R.string.mcp_notification_error, message);
        }

        String text = statusText;
        mainHandler.post(() -> {
            if (!stopRequested && notificationManager != null) {
                notificationManager.notify(NOTIFICATION_ID, buildNotification(text));
            }
        });
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification buildNotification(String statusText) {
        Intent settingsIntent = new Intent(this, SettingsActivity.class);
        settingsIntent.putExtra(SettingsActivity.FRAGMENT_TAG_EXTRA,
                SettingsActivity.MCP_SETTINGS_FRAGMENT);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, settingsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, McpService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPendingIntent = PendingIntent.getService(this, 1, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_mtrl_terminal)
                .setContentTitle(getString(R.string.mcp_notification_title))
                .setContentText(statusText)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(0, getString(R.string.mcp_notification_stop_action), stopPendingIntent)
                .build();
    }

    private void createNotificationChannel() {
        if (notificationManager == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                getString(R.string.mcp_channel_name), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.mcp_notification_channel_description));
        notificationManager.createNotificationChannel(channel);
    }
}
