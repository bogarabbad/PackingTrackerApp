package com.packingtracker.app.api

data class Recepcion(
    val id: Int,
    val idExpedicion: Int,
    val ubicacionId: Int,
    val fechaCierre: String?,
    val usuarioId: Int?,
    val idOrigenUsuario: Int?,
    val creadoEn: String,
    val actualizadoEn: String,
) {
    val abierta: Boolean
        get() = fechaCierre.isNullOrBlank()
}

data class RecepcionLote(
    val id: Int,
    val idRecepcion: Int,
    val idLote: Int,
    val observaciones: String?,
    val usuarioId: Int?,
    val idOrigenUsuario: Int?,
    val creadoEn: String,
    val actualizadoEn: String,
)

data class CreateRecepcionRequest(
    val idExpedicion: Int,
    val ubicacionId: Int,
    val fechaCierre: String? = null,
    val usuarioId: Int? = null,
    val idOrigenUsuario: Int? = null,
)

data class UpdateRecepcionRequest(
    val idExpedicion: Int,
    val ubicacionId: Int,
    val fechaCierre: String? = null,
    val usuarioId: Int? = null,
    val idOrigenUsuario: Int? = null,
)

data class CreateRecepcionLoteRequest(
    val idRecepcion: Int,
    val idLote: Int,
    val observaciones: String? = null,
    val usuarioId: Int? = null,
    val idOrigenUsuario: Int? = null,
)

/** Códigos semilla de `EXPEDICIONES_ESTATUS`. */
object ExpedicionEstatusIds {
    const val ABIERTO = 1
    const val CERRADO = 2
    const val TRANSITO = 3
    const val RECEPCION = 4
    const val FINALIZADO = 5
    const val PENDIENTE_RECEPCION = 6
}
