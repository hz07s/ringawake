package app.ringawake

import app.ringawake.sync.android.FakePush
import app.ringawake.sync.android.PushReceiver

/** The messages of `npm run dev`, only when there is no Firebase and the server is the one of this computer. */
internal fun debugPush(): PushReceiver? = if (BuildConfig.FCM.isEmpty() && "10.0.2.2" in BuildConfig.SERVER) FakePush("http://10.0.2.2:8798") else null
