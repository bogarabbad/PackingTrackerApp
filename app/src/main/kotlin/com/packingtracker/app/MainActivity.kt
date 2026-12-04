package com.packingtracker.app

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.lifecycleScope
import com.packingtracker.app.api.PackingTrackerApi
import com.packingtracker.app.auth.AppModule
import com.packingtracker.app.auth.ModuleAccess
import com.packingtracker.app.auth.UserSession
import com.packingtracker.app.auth.UserSessionStore
import com.packingtracker.app.choferes.ChoferesActivity
import com.packingtracker.app.config.AppConfigStore
import com.packingtracker.app.config.ConfigActivity
import com.packingtracker.app.databinding.ActivityMainBinding
import com.packingtracker.app.embarques.EmbarquesActivity
import com.packingtracker.app.empaque.EmpaqueActivity
import com.packingtracker.app.login.LoginActivity
import com.packingtracker.app.recepciones.RecepcionesActivity
import com.packingtracker.app.ui.UserSessionBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var configStore: AppConfigStore
    private lateinit var sessionStore: UserSessionStore
    private var requiereAuth: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        configStore = AppConfigStore(this)
        sessionStore = UserSessionStore(this)

        binding.gateConfigButton.setOnClickListener { openConfig() }
        binding.homeEmpaqueButton.setOnClickListener { openModule(AppModule.EMPAQUE) }
        binding.homeEmbarquesButton.setOnClickListener { openModule(AppModule.EXPEDICIONES) }
        binding.homeChoferesButton.setOnClickListener { openModule(AppModule.CHOFERES) }
        binding.homeRecepcionesButton.setOnClickListener { openModule(AppModule.RECEPCIONES) }
        binding.menuButton.setOnClickListener {
            binding.drawerLayout.openDrawer(GravityCompat.START)
        }
        binding.drawerContent.drawerEmpaqueButton.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            openModule(AppModule.EMPAQUE)
        }
        binding.drawerContent.drawerEmbarquesButton.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            openModule(AppModule.EXPEDICIONES)
        }
        binding.drawerContent.drawerChoferesButton.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            openModule(AppModule.CHOFERES)
        }
        binding.drawerContent.drawerRecepcionesButton.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            openModule(AppModule.RECEPCIONES)
        }
        binding.drawerContent.drawerConfigButton.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            openConfig()
        }
        binding.drawerContent.drawerLogoutButton.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            logoutUser()
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
                        binding.drawerLayout.closeDrawer(GravityCompat.START)
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            },
        )
    }

    override fun onResume() {
        super.onResume()
        resolveStartup()
    }

    private fun openConfig() {
        startActivity(Intent(this, ConfigActivity::class.java))
    }

    private fun openModule(module: AppModule) {
        val session = sessionStore.load()
        if (!ModuleAccess.canAccess(module, session, requiereAuth)) {
            Toast.makeText(this, R.string.module_access_denied, Toast.LENGTH_LONG).show()
            return
        }
        val target = when (module) {
            AppModule.EMPAQUE -> EmpaqueActivity::class.java
            AppModule.EXPEDICIONES -> EmbarquesActivity::class.java
            AppModule.CHOFERES -> ChoferesActivity::class.java
            AppModule.RECEPCIONES -> RecepcionesActivity::class.java
        }
        startActivity(Intent(this, target))
    }

    private fun logoutUser() {
        sessionStore.clear()
        Toast.makeText(this, R.string.nav_logout_done, Toast.LENGTH_SHORT).show()
        resolveStartup()
    }

    private fun resolveStartup() {
        val config = configStore.load()
        if (!config.enrolled || config.token.isBlank() || config.serverUrl.isBlank()) {
            showGate()
            return
        }

        showLoading()
        lifecycleScope.launch {
            val sessionResult = withContext(Dispatchers.IO) {
                runCatching {
                    PackingTrackerApi(config.serverUrl).getDeviceSession(config.token)
                }
            }

            sessionResult.onSuccess { session ->
                val updated = config.copy(
                    enrolled = true,
                    dispositivoId = session.dispositivoId,
                    dispositivoNombre = session.dispositivoNombre,
                    tokenNombre = session.tokenNombre,
                    requiereAuth = session.requiereAuth,
                )
                configStore.save(updated)
                requiereAuth = session.requiereAuth

                if (session.requiereAuth) {
                    val userSession = sessionStore.load()
                    if (!userSession.isValid()) {
                        startActivity(Intent(this@MainActivity, LoginActivity::class.java))
                        return@onSuccess
                    }
                    showHome(userSession)
                } else {
                    sessionStore.clear()
                    showHome(UserSession())
                }
            }.onFailure {
                showGate()
                Toast.makeText(
                    this@MainActivity,
                    R.string.startup_session_error,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun showLoading() {
        binding.topBar.visibility = View.GONE
        binding.loadingContainer.visibility = View.VISIBLE
        binding.gateContainer.visibility = View.GONE
        binding.homeContainer.visibility = View.GONE
        binding.drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED)
    }

    private fun showGate() {
        binding.topBar.visibility = View.GONE
        binding.loadingContainer.visibility = View.GONE
        binding.gateContainer.visibility = View.VISIBLE
        binding.homeContainer.visibility = View.GONE
        binding.drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED)
    }

    private fun showHome(session: UserSession) {
        binding.topBar.visibility = View.VISIBLE
        binding.loadingContainer.visibility = View.GONE
        binding.gateContainer.visibility = View.GONE
        binding.homeContainer.visibility = View.VISIBLE
        binding.drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED)

        val hasUser = !session.usuarioNombre.isNullOrBlank() || !session.usuarioCodigo.isNullOrBlank()
        binding.drawerContent.drawerLogoutButton.visibility =
            if (hasUser) View.VISIBLE else View.GONE
        UserSessionBar.bind(binding.userSession)

        applyModuleVisibility(session)
    }

    private fun applyModuleVisibility(session: UserSession) {
        val empaque = ModuleAccess.canAccess(AppModule.EMPAQUE, session, requiereAuth)
        val expediciones = ModuleAccess.canAccess(AppModule.EXPEDICIONES, session, requiereAuth)
        val choferes = ModuleAccess.canAccess(AppModule.CHOFERES, session, requiereAuth)
        val recepciones = ModuleAccess.canAccess(AppModule.RECEPCIONES, session, requiereAuth)

        setModuleVisible(binding.homeEmpaqueButton, empaque)
        setModuleVisible(binding.homeEmbarquesButton, expediciones)
        setModuleVisible(binding.homeChoferesButton, choferes)
        setModuleVisible(binding.homeRecepcionesButton, recepciones)

        binding.drawerContent.drawerEmpaqueButton.visibility =
            if (empaque) View.VISIBLE else View.GONE
        binding.drawerContent.drawerEmbarquesButton.visibility =
            if (expediciones) View.VISIBLE else View.GONE
        binding.drawerContent.drawerChoferesButton.visibility =
            if (choferes) View.VISIBLE else View.GONE
        binding.drawerContent.drawerRecepcionesButton.visibility =
            if (recepciones) View.VISIBLE else View.GONE

        val anyModule = empaque || expediciones || choferes || recepciones
        if (!anyModule && requiereAuth) {
            Toast.makeText(this, R.string.home_modules_empty, Toast.LENGTH_LONG).show()
        }
    }

    private fun setModuleVisible(button: View, visible: Boolean) {
        val visibility = if (visible) View.VISIBLE else View.GONE
        button.visibility = visibility
        (button.parent as? View)?.visibility = visibility
    }
}
