package com.onyxdrive.app

import android.app.Application
import android.util.Log

class OnyxDriveApp : Application() {

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "OnyxDrive initialized")
    }

    companion object {
        private const val TAG = "OnyxDriveApp"
    }
}
