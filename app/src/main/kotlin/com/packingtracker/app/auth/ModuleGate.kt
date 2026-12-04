package com.packingtracker.app.auth

import android.app.Activity
import android.widget.Toast
import com.packingtracker.app.R
import com.packingtracker.app.config.AppConfigStore

object ModuleGate {
    /**
     * Si el usuario no puede entrar al módulo, muestra aviso y cierra la Activity.
     * @return true si puede continuar
     */
    fun ensureAccess(activity: Activity, module: AppModule): Boolean {
        val config = AppConfigStore(activity).load()
        val session = UserSessionStore(activity).load()
        if (ModuleAccess.canAccess(module, session, config.requiereAuth)) {
            return true
        }
        Toast.makeText(activity, R.string.module_access_denied, Toast.LENGTH_LONG).show()
        activity.finish()
        return false
    }
}
