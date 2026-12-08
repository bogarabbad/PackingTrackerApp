package com.packingtracker.app.recepciones

import android.content.Intent
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.google.android.material.appbar.MaterialToolbar
import com.packingtracker.app.MainActivity
import com.packingtracker.app.databinding.DrawerContentRecepcionesBinding

object RecepcionesDrawer {
    fun bind(
        activity: AppCompatActivity,
        drawerLayout: DrawerLayout,
        toolbar: MaterialToolbar,
        drawerContent: DrawerContentRecepcionesBinding,
        onConsultarRecepciones: () -> Unit,
        onConsultarExpediciones: () -> Unit,
        onBeforeBack: () -> Boolean = { false },
    ) {
        toolbar.setNavigationOnClickListener {
            drawerLayout.openDrawer(GravityCompat.START)
        }

        drawerContent.drawerCreateRecepcionButton.setOnClickListener {
            drawerLayout.closeDrawer(GravityCompat.START)
        }

        drawerContent.drawerListaRecepcionesButton.setOnClickListener {
            drawerLayout.closeDrawer(GravityCompat.START)
            onConsultarRecepciones()
        }

        drawerContent.drawerListaExpedicionesButton.setOnClickListener {
            drawerLayout.closeDrawer(GravityCompat.START)
            onConsultarExpediciones()
        }

        drawerContent.drawerHomeButton.setOnClickListener {
            drawerLayout.closeDrawer(GravityCompat.START)
            activity.startActivity(
                Intent(activity, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
                ),
            )
            activity.finish()
        }

        activity.onBackPressedDispatcher.addCallback(
            activity,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    when {
                        onBeforeBack() -> Unit
                        drawerLayout.isDrawerOpen(GravityCompat.START) -> {
                            drawerLayout.closeDrawer(GravityCompat.START)
                        }
                        else -> {
                            isEnabled = false
                            activity.onBackPressedDispatcher.onBackPressed()
                            isEnabled = true
                        }
                    }
                }
            },
        )
    }
}
