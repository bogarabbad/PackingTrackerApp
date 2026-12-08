package com.packingtracker.app.recepciones

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.packingtracker.app.R
import com.packingtracker.app.api.ApiCredentials
import com.packingtracker.app.api.ApiCredentialsResolver
import com.packingtracker.app.api.ApiException
import com.packingtracker.app.api.ExpedicionCargaLote
import com.packingtracker.app.api.LoteTipo
import com.packingtracker.app.api.PackingTrackerApi
import com.packingtracker.app.auth.AppModule
import com.packingtracker.app.auth.ModuleGate
import com.packingtracker.app.auth.UserSessionStore
import com.packingtracker.app.config.AppConfigStore
import com.packingtracker.app.databinding.ActivityRecepcionesPendientesBinding
import com.packingtracker.app.databinding.DialogRecepcionLoteContenidoBinding
import com.packingtracker.app.databinding.ItemLoteBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RecepcionesPendientesActivity : AppCompatActivity() {
    private lateinit var binding: ActivityRecepcionesPendientesBinding
    private lateinit var configStore: AppConfigStore
    private lateinit var sessionStore: UserSessionStore

    private val adapter = PendientesAdapter { row ->
        openLoteContenido(row)
    }

    private val recepcionId: Int by lazy { intent.getIntExtra(EXTRA_RECEPCION_ID, 0) }
    private val expedicionId: Int by lazy { intent.getIntExtra(EXTRA_EXPEDICION_ID, 0) }
    private val ubicacionId: Int by lazy { intent.getIntExtra(EXTRA_UBICACION_ID, 0) }
    private val ubicacionLabel: String by lazy {
        intent.getStringExtra(EXTRA_UBICACION_LABEL).orEmpty()
    }
    private val recepcionAbierta: Boolean by lazy {
        intent.getBooleanExtra(EXTRA_RECEPCION_ABIERTA, false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ModuleGate.ensureAccess(this, AppModule.RECEPCIONES)) {
            return
        }
        if (recepcionId < 1 || expedicionId < 1 || ubicacionId < 1) {
            Toast.makeText(this, R.string.recepciones_pendientes_invalid, Toast.LENGTH_LONG).show()
            finish()
            return
        }

        binding = ActivityRecepcionesPendientesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        configStore = AppConfigStore(this)
        sessionStore = UserSessionStore(this)

        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.retryButton.setOnClickListener { loadPendientes() }
        binding.subtitleText.text = if (ubicacionLabel.isNotBlank()) {
            getString(R.string.recepciones_pendientes_subtitle, ubicacionLabel)
        } else {
            getString(R.string.recepciones_pendientes_subtitle_id, ubicacionId)
        }
        binding.lotesRecycler.layoutManager = LinearLayoutManager(this)
        binding.lotesRecycler.adapter = adapter
        binding.lotesRecycler.addItemDecoration(
            DividerItemDecoration(this, DividerItemDecoration.VERTICAL),
        )
        loadPendientes()
    }

    private fun loadPendientes() {
        val credentials = resolveCredentials() ?: return
        showState(State.LOADING)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val api = PackingTrackerApi(configStore.load().serverUrl)
                    val tipos = api.listLotesTipos(credentials, activo = true, items = 100)
                        .associateBy { it.id }
                    val destinoIds = loadDestinoLoteIds(api, credentials, ubicacionId)
                    val recibidos = loadRecibidos(api, credentials, recepcionId)
                    val carga = api.getExpedicionCarga(credentials, expedicionId)
                    val pending = carga.lotes
                        .asSequence()
                        .filter { it.embarcadoDirecto && it.padreId == null }
                        .filter { it.id in destinoIds }
                        .filter { it.id !in recibidos }
                        .sortedBy { it.id }
                        .map { lote ->
                            PendienteRow(
                                lote = lote,
                                tipo = tipos[lote.idTipo] ?: lote.tipo?.let {
                                    LoteTipo(
                                        id = it.id,
                                        codigo = it.codigo,
                                        nombre = it.nombre,
                                        activo = true,
                                        esFinal = it.esFinal,
                                    )
                                },
                            )
                        }
                        .toList()
                    pending
                }
            }
            result.onSuccess { rows ->
                adapter.submit(rows)
                showState(if (rows.isEmpty()) State.EMPTY else State.LIST)
            }.onFailure { error ->
                binding.errorMessage.text = mapError(error)
                showState(State.ERROR)
            }
        }
    }

    private fun openLoteContenido(row: PendienteRow) {
        val credentials = resolveCredentials() ?: return
        val dialogBinding = DialogRecepcionLoteContenidoBinding.inflate(layoutInflater)
        dialogBinding.loteHeaderText.text = getString(R.string.recepciones_contenido_header, row.lote.id)
        dialogBinding.loteTipoText.text = row.tipoLabel(this)
        dialogBinding.observacionesSection.visibility =
            if (recepcionAbierta) View.VISIBLE else View.GONE

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.recepciones_contenido_dialog_title)
            .setView(dialogBinding.root)
            .setNegativeButton(android.R.string.cancel, null)

        if (recepcionAbierta) {
            builder.setPositiveButton(R.string.recepciones_observaciones_confirm) { _, _ ->
                val observaciones = dialogBinding.observacionesInput.text?.toString()
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                setResult(
                    RESULT_OK,
                    Intent()
                        .putExtra(EXTRA_RESULT_LOTE_ID, row.lote.id)
                        .putExtra(EXTRA_RESULT_OBSERVACIONES, observaciones),
                )
                finish()
            }
        }

        val dialog = builder.show()
        dialogBinding.contenidoList.removeAllViews()
        val loading = android.widget.TextView(this).apply {
            text = getString(R.string.recepciones_contenido_loading)
            setTextColor(getColor(R.color.on_surface_variant))
            textSize = 13f
        }
        dialogBinding.contenidoList.addView(loading)

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    LoteRecepcionContenidoLoader.load(
                        api = PackingTrackerApi(configStore.load().serverUrl),
                        credentials = credentials,
                        loteId = row.lote.id,
                    )
                }
            }
            if (!dialog.isShowing) return@launch
            result.onSuccess { contenido ->
                dialogBinding.loteTipoText.text = buildString {
                    append(contenido.raiz.tipoNombre)
                    append(" · ")
                    append(
                        if (contenido.raiz.esFinal) {
                            getString(R.string.recepciones_contenido_kind_final)
                        } else {
                            getString(R.string.recepciones_contenido_kind_agrupador)
                        },
                    )
                }
                RecepcionLoteContenidoUi.render(this@RecepcionesPendientesActivity, dialogBinding.contenidoList, contenido)
            }.onFailure { error ->
                dialogBinding.contenidoList.removeAllViews()
                val errorView = android.widget.TextView(this@RecepcionesPendientesActivity).apply {
                    text = mapError(error)
                    setTextColor(getColor(R.color.on_surface_variant))
                    textSize = 13f
                }
                dialogBinding.contenidoList.addView(errorView)
            }
        }
    }

    private fun loadDestinoLoteIds(
        api: PackingTrackerApi,
        credentials: ApiCredentials,
        ubicacionId: Int,
    ): Set<Int> {
        val ids = LinkedHashSet<Int>()
        var page = 1
        while (true) {
            val result = api.listLotesUbicaciones(
                credentials = credentials,
                idTipo = ID_TIPO_DESTINO,
                ubicacionId = ubicacionId,
                page = page,
                items = 100,
            )
            result.items.forEach { ids.add(it.idLote) }
            if (page >= result.meta.pages || result.items.isEmpty()) {
                break
            }
            page += 1
        }
        return ids
    }

    private fun loadRecibidos(
        api: PackingTrackerApi,
        credentials: ApiCredentials,
        recepcionId: Int,
    ): Set<Int> {
        val ids = LinkedHashSet<Int>()
        var page = 1
        while (true) {
            val result = api.listRecepcionLotes(
                credentials = credentials,
                idRecepcion = recepcionId,
                page = page,
                items = 100,
            )
            result.items.forEach { ids.add(it.idLote) }
            if (page >= result.meta.pages || result.items.isEmpty()) {
                break
            }
            page += 1
        }
        return ids
    }

    private fun showState(state: State) {
        binding.loadingContainer.visibility = if (state == State.LOADING) View.VISIBLE else View.GONE
        binding.lotesRecycler.visibility = if (state == State.LIST) View.VISIBLE else View.GONE
        binding.emptyContainer.visibility = if (state == State.EMPTY) View.VISIBLE else View.GONE
        binding.errorContainer.visibility = if (state == State.ERROR) View.VISIBLE else View.GONE
    }

    private fun resolveCredentials(): ApiCredentials? {
        val credentials = ApiCredentialsResolver.resolve(configStore.load(), sessionStore.load())
        if (credentials == null) {
            Toast.makeText(this, R.string.recepciones_error_auth, Toast.LENGTH_LONG).show()
        }
        return credentials
    }

    private fun mapError(error: Throwable): String {
        return when {
            error is ApiException -> getString(R.string.recepciones_error_generic, error.code)
            else -> getString(R.string.recepciones_error_network)
        }
    }

    private enum class State { LOADING, LIST, EMPTY, ERROR }

    private data class PendienteRow(
        val lote: ExpedicionCargaLote,
        val tipo: LoteTipo?,
    ) {
        fun tipoLabel(context: Context): String {
            val nombre = tipo?.nombre?.takeIf { it.isNotBlank() }
                ?: lote.tipo?.nombre?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.empaque_list_tipo_fallback, lote.idTipo)
            val kind = if (tipo?.esFinal == true || lote.tipo?.esFinal == true) {
                context.getString(R.string.recepciones_contenido_kind_final)
            } else {
                context.getString(R.string.recepciones_contenido_kind_agrupador)
            }
            return "$nombre · $kind"
        }
    }

    private class PendientesAdapter(
        private val onClick: (PendienteRow) -> Unit,
    ) : RecyclerView.Adapter<PendientesAdapter.Holder>() {
        private var rows: List<PendienteRow> = emptyList()

        fun submit(value: List<PendienteRow>) {
            rows = value
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val binding = ItemLoteBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return Holder(binding)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(rows[position], onClick)
        }

        override fun getItemCount(): Int = rows.size

        class Holder(
            private val binding: ItemLoteBinding,
        ) : RecyclerView.ViewHolder(binding.root) {
            fun bind(row: PendienteRow, onClick: (PendienteRow) -> Unit) {
                val context = binding.root.context
                binding.loteIdText.text = context.getString(R.string.recepciones_pendientes_item_id, row.lote.id)
                binding.loteTipoText.text = row.tipoLabel(context)
                binding.loteMetaText.text = context.getString(R.string.recepciones_pendientes_item_meta)
                binding.root.setOnClickListener { onClick(row) }
            }
        }
    }

    companion object {
        const val EXTRA_RECEPCION_ID = "recepcion_id"
        const val EXTRA_EXPEDICION_ID = "expedicion_id"
        const val EXTRA_UBICACION_ID = "ubicacion_id"
        const val EXTRA_UBICACION_LABEL = "ubicacion_label"
        const val EXTRA_RECEPCION_ABIERTA = "recepcion_abierta"
        const val EXTRA_RESULT_LOTE_ID = "result_lote_id"
        const val EXTRA_RESULT_OBSERVACIONES = "result_observaciones"

        private const val ID_TIPO_DESTINO = 2

        fun intent(
            context: Context,
            recepcionId: Int,
            expedicionId: Int,
            ubicacionId: Int,
            ubicacionLabel: String?,
            recepcionAbierta: Boolean,
        ): Intent {
            return Intent(context, RecepcionesPendientesActivity::class.java)
                .putExtra(EXTRA_RECEPCION_ID, recepcionId)
                .putExtra(EXTRA_EXPEDICION_ID, expedicionId)
                .putExtra(EXTRA_UBICACION_ID, ubicacionId)
                .putExtra(EXTRA_UBICACION_LABEL, ubicacionLabel)
                .putExtra(EXTRA_RECEPCION_ABIERTA, recepcionAbierta)
        }
    }
}
