package com.packingtracker.app.auth

/**
 * Códigos de permiso del API (`PERMISOS.CODIGO`) usados por la app.
 *
 * Módulos ↔ permisos (cualquiera basta para ver el módulo):
 * - Empaque: lotes / productos / referencias
 * - Expediciones (Embarques): crear expedición y embarcar/desembarcar
 * - Choferes: iniciar / llegar (estacionar) / salir
 * - Recepciones: crear/editar recepciones y recibir lotes
 *
 * Roles semilla del API:
 * - empacador → Empaque + Recepciones
 * - embarque → Expediciones (cargar/descargar; sin tránsito ni recepciones)
 * - supervisor → Expediciones + Recepciones (+ ubicaciones.todas)
 * - chofer → Choferes (solo tránsito)
 * - admin → todos
 */
object AppPermissions {
    const val LOTES_CREAR = "lotes.crear"
    const val LOTES_EDITAR = "lotes.editar"
    const val LOTES_PRODUCTOS_CREAR = "lotes_productos.crear"
    const val LOTES_REFERENCIAS_CREAR = "lotes_referencias.crear"

    const val EXPEDICIONES_CREAR = "expediciones.crear"
    const val EXPEDICIONES_EDITAR = "expediciones.editar"
    const val EXPEDICIONES_INICIAR = "expediciones.iniciar"
    const val EXPEDICIONES_LLEGAR = "expediciones.llegar"
    const val EXPEDICIONES_SALIR = "expediciones.salir"
    const val EXPEDICIONES_LOTES_CREAR = "expediciones_lotes.crear"
    const val EXPEDICIONES_LOTES_ELIMINAR = "expediciones_lotes.eliminar"

    const val RECEPCIONES_CREAR = "recepciones.crear"
    const val RECEPCIONES_EDITAR = "recepciones.editar"
    const val RECEPCIONES_LOTES_CREAR = "recepciones_lotes.crear"
}

enum class AppModule(
    val requiredAnyOf: Set<String>,
) {
    EMPAQUE(
        setOf(
            AppPermissions.LOTES_CREAR,
            AppPermissions.LOTES_EDITAR,
            AppPermissions.LOTES_PRODUCTOS_CREAR,
            AppPermissions.LOTES_REFERENCIAS_CREAR,
        ),
    ),
    EXPEDICIONES(
        setOf(
            AppPermissions.EXPEDICIONES_CREAR,
            AppPermissions.EXPEDICIONES_LOTES_CREAR,
            AppPermissions.EXPEDICIONES_LOTES_ELIMINAR,
        ),
    ),
    CHOFERES(
        setOf(
            AppPermissions.EXPEDICIONES_INICIAR,
            AppPermissions.EXPEDICIONES_LLEGAR,
            AppPermissions.EXPEDICIONES_SALIR,
        ),
    ),
    RECEPCIONES(
        setOf(
            AppPermissions.RECEPCIONES_CREAR,
            AppPermissions.RECEPCIONES_EDITAR,
            AppPermissions.RECEPCIONES_LOTES_CREAR,
        ),
    ),
}

object ModuleAccess {
    /**
     * Sin autenticación de usuario (token de equipo libre) se permiten todos los módulos.
     * Con usuario, hace falta al menos un permiso del módulo.
     */
    fun canAccess(
        module: AppModule,
        session: UserSession,
        requiereAuth: Boolean,
    ): Boolean {
        if (!requiereAuth) {
            return true
        }
        if (!session.isValid()) {
            return false
        }
        return module.requiredAnyOf.any { session.hasPermission(it) }
    }
}
