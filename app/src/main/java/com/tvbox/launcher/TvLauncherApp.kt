package com.tvbox.launcher

import android.app.Application

class TvLauncherApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Monitora o cabo HDMI para restaurar a tela original automaticamente ao desconectar.
        HdmiMonitor.register(this)
        // Processo recriado com o Modo TV ativo: volta a travar a tela na horizontal.
        LandscapeLock.ensure(this)
    }
}
