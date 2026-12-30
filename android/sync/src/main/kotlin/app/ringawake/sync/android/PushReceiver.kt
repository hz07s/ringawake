package app.ringawake.sync.android

import android.content.Context
import android.util.Log
import app.ringawake.sync.Push
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking

/** The only door by which messages arrive. It gives them to [Sync.received], and its address to [Sync.registered]. */
interface PushReceiver {
    /** There is an account. It can be called again. */
    fun start(sync: Sync)

    /** There is no longer one. */
    fun stop()
}

/**
 * Firebase Cloud Messaging. The four values are those of the Firebase project, and they are not secret, but they belong to the
 * configuration of each build and not to this repository. Without them, do not create this.
 */
class Fcm(context: Context, projectId: String, appId: String, apiKey: String, senderId: String) : PushReceiver {
    init {
        // Also before the first unlock: without it the message of a friend would find nobody.
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context, FirebaseOptions.Builder().setProjectId(projectId).setApplicationId(appId).setApiKey(apiKey).setGcmSenderId(senderId).build())
        }
    }

    override fun start(sync: Sync) {
        // The answer goes to `onRegistered`. If it fails, it is asked again the next time that the app starts.
        FirebaseMessaging.getInstance().register().addOnFailureListener { Log.w("RingAwakeSync", "Not registered in FCM: ${it.javaClass.simpleName}") }
    }

    /** The server no longer has where to send: closing the session deleted the address there. */
    override fun stop() = Unit
}

/** In a thread of its own. Google keeps the phone awake until it returns, some 10 seconds at most. */
class FcmService : FirebaseMessagingService() {
    override fun onRegistered(installationId: String) {
        Sync.current()?.registered(Push("fid", installationId))
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val sync = Sync.current() ?: return
        runBlocking { sync.received(message.data) }
    }

    override fun onDeletedMessages() {
        Sync.current()?.ask()
    }
}
