package sa.phantom.drive;

import android.service.notification.NotificationListenerService;

/**
 * Exists only so Android allows MediaSessionManager.getActiveSessions() (now-playing info).
 * It deliberately overrides no notification callbacks: PHANTOM never reads, stores or
 * sends notification text. The user enables it explicitly in Android settings.
 */
public class MediaListener extends NotificationListenerService { }
