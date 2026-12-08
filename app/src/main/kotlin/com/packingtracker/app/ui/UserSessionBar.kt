package com.packingtracker.app.ui

import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.packingtracker.app.R
import com.packingtracker.app.auth.UserSessionStore
import com.packingtracker.app.databinding.DialogUserSessionBinding
import com.packingtracker.app.databinding.IncludeUserSessionBinding
import com.packingtracker.app.databinding.ItemUserRoleBinding

object UserSessionBar {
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
        val session = UserSessionStore(context).load()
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

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.user_session_dialog_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.user_session_close, null)
            .show()
    }
}
