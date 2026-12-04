package com.packingtracker.app.embarques

import android.content.Context
import com.packingtracker.app.R
import com.packingtracker.app.api.Expedicion
import com.packingtracker.app.api.ExpedicionEstatusIds

object ExpedicionEstatusLabel {
    fun of(context: Context, expedicion: Expedicion): String {
        val res = when (expedicion.idEstatus) {
            ExpedicionEstatusIds.ABIERTO -> R.string.embarques_estatus_abierta
            ExpedicionEstatusIds.CERRADO -> R.string.embarques_estatus_cerrada
            ExpedicionEstatusIds.TRANSITO -> R.string.embarques_estatus_transito
            ExpedicionEstatusIds.RECEPCION -> R.string.embarques_estatus_recepcion
            ExpedicionEstatusIds.FINALIZADO -> R.string.embarques_estatus_finalizada
            ExpedicionEstatusIds.PENDIENTE_RECEPCION -> R.string.embarques_estatus_pendiente_recepcion
            else -> R.string.embarques_estatus_cerrada
        }
        return context.getString(res)
    }
}
