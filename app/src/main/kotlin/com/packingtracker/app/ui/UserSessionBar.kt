package com.packingtracker.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.packingtracker.app.R
import com.packingtracker.app.api.ApiCredentialsResolver
import com.packingtracker.app.api.PackingTrackerApi
import com.packingtracker.app.auth.UserSession
import com.packingtracker.app.auth.UserSessionStore
import com.packingtracker.app.config.AppConfigStore
import com.packingtracker.app.databinding.DialogUserSessionBinding
import com.packingtracker.app.databinding.IncludeUserSessionBinding
import com.packingtracker.app.databinding.ItemUserRoleBinding
import com.packingtracker.app.login.LoginActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object UserSessionBar {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun bind(binding: IncludeUserSessionBinding) {
        bind(binding.userSessionBar, binding.toolbarUserName)
    }

    fun bind(container: View, nameView: TextView) {
        val session = UserSessionStore(container.context).load()
        val label = when {
            !session.isValid() -> null
            !session.usuarioNombre.isNullOrBlank() -> session.usuarioNombre
            !session.usuarioCodigo.isNullOrBlank() -> session.usuarioCodigo
            else -> null
        }
        if (label.isNullOrBlank()) {
            container.visibility = View.GONE
            container.setOnClickListener(null)
            container.isClickable = false
        } else {
            container.visibility = View.VISIBLE
            container.isClickable = true
            nameView.text = label
            container.setOnClickListener { showSessionDialog(it) }
        }
    }

    private fun showSessionDialog(anchor: View) {
        val context = anchor.context
        val sessionStore = UserSessionStore(context)
        val session = sessionStore.load()
        if (!session.isValid()) {
            return
        }

        val inflater = LayoutInflater.from(context)
        val dialogBinding = DialogUserSessionBinding.inflate(inflater)
        val empty = context.getString(R.string.user_session_empty)
        dialogBinding.userSessionNombreValue.text =
            session.usuarioNombre?.takeIf { it.isNotBlank() } ?: empty
        dialogBinding.userSessionUsuarioValue.text =
            session.usuarioCodigo?.takeIf { it.isNotBlank() } ?: empty
        dialogBinding.userSessionUbicacionValue.text = ubicacionText(context, session, empty)

        dialogBinding.userSessionRolesList.removeAllViews()
        if (session.roles.isEmpty()) {
            dialogBinding.userSessionRolesEmpty.visibility = View.VISIBLE
            dialogBinding.userSessionRolesList.visibility = View.GONE
        } else {
            dialogBinding.userSessionRolesEmpty.visibility = View.GONE
            dialogBinding.userSessionRolesList.visibility = View.VISIBLE
            session.roles.forEach { role ->
                val row = ItemUserRoleBinding.inflate(inflater, dialogBinding.userSessionRolesList, true)
                row.userRoleNombreText.text = role.nombre.ifBlank { role.codigo }
                row.userRoleCodigoText.text =
                    context.getString(R.string.user_session_role_codigo, role.codigo)
            }
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.user_session_dialog_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.user_session_close, null)
            .show()

        dialogBinding.userSessionLogoutButton.setOnClickListener {
            dialog.dismiss()
            logout(context, sessionStore)
        }

        maybeResolveUbicacionLabel(
            sessionStore = sessionStore,
            session = session,
            valueView = dialogBinding.userSessionUbicacionValue,
            empty = empty,
        )
    }

    private fun logout(context: Context, sessionStore: UserSessionStore) {
        sessionStore.clear()
        Toast.makeText(context, R.string.nav_logout_done, Toast.LENGTH_SHORT).show()
        val intent = Intent(context, LoginActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
        )
        context.startActivity(intent)
        (context as? Activity)?.finish()
    }

    private fun ubicacionText(context: Context, session: UserSession, empty: String): String {
        session.usuarioUbicacionLabel?.takeIf { it.isNotBlank() }?.let { return it }
        val id = session.usuarioUbicacionId ?: return empty
        return context.getString(R.string.user_session_ubicacion_fallback, id)
    }

    private fun maybeResolveUbicacionLabel(
        sessionStore: UserSessionStore,
        session: UserSession,
        valueView: TextView,
        empty: String,
    ) {
        val ubicacionId = session.usuarioUbicacionId
        if (ubicacionId == null) {
            valueView.text = empty
            return
        }
        if (!session.usuarioUbicacionLabel.isNullOrBlank()) {
            return
        }

        val context = valueView.context
        val config = AppConfigStore(context).load()
        val credentials = ApiCredentialsResolver.resolve(config, session) ?: return
        if (config.serverUrl.isBlank()) {
            return
        }

        scope.launch {
            val label = withContext(Dispatchers.IO) {
                runCatching {
                    PackingTrackerApi(config.serverUrl)
                        .getUbicacion(credentials, ubicacionId)
                        .displayLabel()
                }.getOrNull()
            } ?: return@launch

            sessionStore.save(session.copy(usuarioUbicacionLabel = label))
            if (valueView.isAttachedToWindow) {
                valueView.text = label
            }
        }
    }
}
