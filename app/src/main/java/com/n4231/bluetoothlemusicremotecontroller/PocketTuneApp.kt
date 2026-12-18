package com.n4231.bluetoothlemusicremotecontroller

import android.app.Application
import android.content.Context
import com.n4231.bluetoothlemusicremotecontroller.ble.BleClientManager
import com.n4231.bluetoothlemusicremotecontroller.ble.BleServerManager
import com.n4231.bluetoothlemusicremotecontroller.data.SettingsRepository
import com.n4231.bluetoothlemusicremotecontroller.media.AudioOutputMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settingsRepository = SettingsRepository(appContext)
    val bleClientManager = BleClientManager(appContext)
    val bleServerManager = BleServerManager(appContext)
    val audioOutputMonitor = AudioOutputMonitor(appContext)

    init {
        bleClientManager.onDeviceConnected = { address, name ->
            appScope.launch {
                settingsRepository.setLastConnectedDevice(address, name)
            }
        }
    }
}

class PocketTuneApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
