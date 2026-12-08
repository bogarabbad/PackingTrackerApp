package com.packingtracker.app.auth

import android.content.Context

data class UserRole(
    val id: Int,
    val codigo: String,
    val nombre: String,
)

data class UserSession(
    val accessToken: String = "",
    val expiresAtEpochMs: Long = 0L,
    val usuarioId: Int? = null,
    val usuarioCodigo: String? = null,
    val usuarioNombre: String? = null,
    val usuarioUbicacionId: Int? = null,
    val usuarioUbicacionLabel: String? = null,
    val permisos: Set<String> = emptySet(),
    val roles: List<UserRole> = emptyList(),
) {
    val hasUbicacion: Boolean
        get() = usuarioUbicacionId != null

    fun isValid(nowEpochMs: Long = System.currentTimeMillis()): Boolean {
        if (accessToken.isBlank()) return false
        if (expiresAtEpochMs <= 0L) return true
        return nowEpochMs < expiresAtEpochMs
    }

    fun hasPermission(codigo: String): Boolean = permisos.contains(codigo)

    fun isAdmin(): Boolean = roles.any { it.codigo == "admin" }

    /** Puede operar tránsito de una expedición tomada por `choferUsuarioId`. */
    fun canManageExpedicionTransito(choferUsuarioId: Int?): Boolean {
        if (choferUsuarioId == null) {
            return true
        }
        if (isAdmin()) {
            return true
        }
        return usuarioId != null && usuarioId == choferUsuarioId
    }
}

class UserSessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): UserSession = UserSession(
        accessToken = prefs.getString(KEY_ACCESS_TOKEN, "") ?: "",
        expiresAtEpochMs = prefs.getLong(KEY_EXPIRES_AT, 0L),
        usuarioId = prefs.getIntOrNull(KEY_USUARIO_ID),
        usuarioCodigo = prefs.getString(KEY_USUARIO_CODIGO, null),
        usuarioNombre = prefs.getString(KEY_USUARIO_NOMBRE, null),
        usuarioUbicacionId = prefs.getIntOrNull(KEY_USUARIO_UBICACION_ID),
        usuarioUbicacionLabel = prefs.getString(KEY_USUARIO_UBICACION_LABEL, null),
        permisos = prefs.getStringSet(KEY_PERMISOS, emptySet())?.toSet() ?: emptySet(),
        roles = parseRoles(prefs.getString(KEY_ROLES, null)),
    )

    fun save(session: UserSession) {
        prefs.edit()
            .putString(KEY_ACCESS_TOKEN, session.accessToken)
            .putLong(KEY_EXPIRES_AT, session.expiresAtEpochMs)
            .putIntOrClear(KEY_USUARIO_ID, session.usuarioId)
            .putString(KEY_USUARIO_CODIGO, session.usuarioCodigo)
            .putString(KEY_USUARIO_NOMBRE, session.usuarioNombre)
            .putIntOrClear(KEY_USUARIO_UBICACION_ID, session.usuarioUbicacionId)
            .putString(KEY_USUARIO_UBICACION_LABEL, session.usuarioUbicacionLabel)
            .putStringSet(KEY_PERMISOS, HashSet(session.permisos))
            .putString(KEY_ROLES, encodeRoles(session.roles))
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun android.content.SharedPreferences.getIntOrNull(key: String): Int? {
        if (!contains(key)) return null
        val value = getInt(key, -1)
        return if (value > 0) value else null
    }

    private fun android.content.SharedPreferences.Editor.putIntOrClear(
        key: String,
        value: Int?,
    ): android.content.SharedPreferences.Editor {
        return if (value == null) remove(key) else putInt(key, value)
    }

    companion object {
        private const val PREFS_NAME = "packing_tracker_user_session"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_USUARIO_ID = "usuario_id"
        private const val KEY_USUARIO_CODIGO = "usuario_codigo"
        private const val KEY_USUARIO_NOMBRE = "usuario_nombre"
        private const val KEY_USUARIO_UBICACION_ID = "usuario_ubicacion_id"
        private const val KEY_USUARIO_UBICACION_LABEL = "usuario_ubicacion_label"
        private const val KEY_PERMISOS = "permisos"
        private const val KEY_ROLES = "roles"
        private const val ROLE_SEP = "\u001e"
        private const val FIELD_SEP = "\u001f"

        private fun encodeRoles(roles: List<UserRole>): String {
            if (roles.isEmpty()) return ""
            return roles.joinToString(ROLE_SEP) { role ->
                listOf(role.id.toString(), role.codigo, role.nombre).joinToString(FIELD_SEP)
            }
        }

        private fun parseRoles(raw: String?): List<UserRole> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw.split(ROLE_SEP).mapNotNull { entry ->
                val parts = entry.split(FIELD_SEP)
                if (parts.size < 3) return@mapNotNull null
                val id = parts[0].toIntOrNull() ?: return@mapNotNull null
                UserRole(
                    id = id,
                    codigo = parts[1],
                    nombre = parts[2],
                )
            }
        }
    }
}
