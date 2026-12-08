package com.packingtracker.app.recepciones

import com.packingtracker.app.api.ApiCredentials
import com.packingtracker.app.api.Lote
import com.packingtracker.app.api.LoteProducto
import com.packingtracker.app.api.LoteReferencia
import com.packingtracker.app.api.LoteTipo
import com.packingtracker.app.api.PackingTrackerApi
import com.packingtracker.app.api.ReferenciaTipo
import com.packingtracker.app.api.UnidadMedida

data class LoteArbolNodo(
    val lote: Lote,
    val tipoNombre: String,
    val esFinal: Boolean,
    val hijos: List<LoteArbolNodo> = emptyList(),
    val productos: List<LoteProducto> = emptyList(),
    val referencias: List<LoteReferencia> = emptyList(),
)

data class LoteRecepcionContenido(
    val raiz: LoteArbolNodo,
    val tiposById: Map<Int, LoteTipo>,
    val unidadesById: Map<Int, UnidadMedida>,
    val referenciasTiposById: Map<Int, ReferenciaTipo>,
)

object LoteRecepcionContenidoLoader {
    private const val PAGE_SIZE = 100
    private const val MAX_DEPTH = 12

    fun load(
        api: PackingTrackerApi,
        credentials: ApiCredentials,
        loteId: Int,
        tiposById: Map<Int, LoteTipo> = emptyMap(),
    ): LoteRecepcionContenido {
        val tipos = tiposById.ifEmpty {
            api.listLotesTipos(credentials, activo = true, items = PAGE_SIZE)
                .associateBy { it.id }
        }
        val unidades = api.listUnidadesMedida(credentials).associateBy { it.id }
        val referenciasTipos = api.listReferenciasTipos(credentials).associateBy { it.id }
        val raiz = loadNodo(
            api = api,
            credentials = credentials,
            loteId = loteId,
            tiposById = tipos,
            depth = 0,
        )
        return LoteRecepcionContenido(
            raiz = raiz,
            tiposById = tipos,
            unidadesById = unidades,
            referenciasTiposById = referenciasTipos,
        )
    }

    private fun loadNodo(
        api: PackingTrackerApi,
        credentials: ApiCredentials,
        loteId: Int,
        tiposById: Map<Int, LoteTipo>,
        depth: Int,
    ): LoteArbolNodo {
        val lote = api.getLote(credentials, loteId)
        val tipo = tiposById[lote.idTipo]
        val esFinal = tipo?.esFinal == true
        val tipoNombre = tipo?.nombre?.takeIf { it.isNotBlank() }
            ?: tipo?.codigo?.takeIf { it.isNotBlank() }
            ?: "Tipo #${lote.idTipo}"
        val referencias = api.listLotesReferencias(
            credentials = credentials,
            idLote = loteId,
            page = 1,
            items = PAGE_SIZE,
        ).items

        if (esFinal) {
            val productos = api.listLotesProductos(
                credentials = credentials,
                idLote = loteId,
                page = 1,
                items = PAGE_SIZE,
            ).items
            return LoteArbolNodo(
                lote = lote,
                tipoNombre = tipoNombre,
                esFinal = true,
                productos = productos,
                referencias = referencias,
            )
        }

        val hijosDirectos = if (depth >= MAX_DEPTH) {
            emptyList()
        } else {
            listAllHijos(api, credentials, loteId)
        }
        val hijos = hijosDirectos.map { hijo ->
            loadNodo(
                api = api,
                credentials = credentials,
                loteId = hijo.id,
                tiposById = tiposById,
                depth = depth + 1,
            )
        }
        return LoteArbolNodo(
            lote = lote,
            tipoNombre = tipoNombre,
            esFinal = false,
            hijos = hijos,
            referencias = referencias,
        )
    }

    private fun listAllHijos(
        api: PackingTrackerApi,
        credentials: ApiCredentials,
        padreId: Int,
    ): List<Lote> {
        val all = ArrayList<Lote>()
        var page = 1
        while (true) {
            val result = api.listLotes(
                credentials = credentials,
                page = page,
                items = PAGE_SIZE,
                padreId = padreId,
            )
            all.addAll(result.items)
            if (page >= result.meta.pages || result.items.isEmpty()) {
                break
            }
            page += 1
        }
        return all.sortedBy { it.id }
    }
}
