package com.packingtracker.app.recepciones

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.packingtracker.app.R
import com.packingtracker.app.api.ApiCredentials
import com.packingtracker.app.api.ApiCredentialsResolver
import com.packingtracker.app.api.ApiException
import com.packingtracker.app.api.CreateRecepcionLoteRequest
import com.packingtracker.app.api.CreateRecepcionRequest
import com.packingtracker.app.api.Expedicion
import com.packingtracker.app.api.ExpedicionEstatusIds
import com.packingtracker.app.api.PackingTrackerApi
import com.packingtracker.app.api.Recepcion
import com.packingtracker.app.api.RecepcionLote
import com.packingtracker.app.api.Ubicacion
import com.packingtracker.app.api.UnidadTransporte
import com.packingtracker.app.api.UpdateRecepcionRequest
import com.packingtracker.app.auth.AppModule
import com.packingtracker.app.auth.ModuleGate
import com.packingtracker.app.auth.UserSessionStore
import com.packingtracker.app.config.AppConfigStore
import com.packingtracker.app.databinding.ActivityRecepcionesBinding
import com.packingtracker.app.databinding.DialogRecepcionLoteContenidoBinding
import com.packingtracker.app.databinding.ItemLoteContenidoBinding
import com.packingtracker.app.embarques.ExpedicionEstatusLabel
import com.packingtracker.app.embarques.ExpedicionesListaFragment
import com.packingtracker.app.login.LoginActivity
import com.packingtracker.app.ui.ClientDateTime
import com.packingtracker.app.ui.UserSessionBar
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RecepcionesActivity :
    AppCompatActivity(),
    ExpedicionesListaFragment.Listener,
    ExpedicionesListaFragment.Host,
    RecepcionesListaFragment.Listener,
    RecepcionesListaFragment.Host {

    private lateinit var binding: ActivityRecepcionesBinding
    private lateinit var configStore: AppConfigStore
    private lateinit var sessionStore: UserSessionStore

    private var unidades: List<UnidadTransporte> = emptyList()
    private var defaultUbicacion: Ubicacion? = null
    private var overrideUbicacion: Ubicacion? = null
    private var selectedExpedicion: Expedicion? = null
    private var loadedRecepcion: LoadedRecepcion? = null

    private val pendientesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val loteId = data.getIntExtra(RecepcionesPendientesActivity.EXTRA_RESULT_LOTE_ID, 0)
        if (loteId < 1) return@registerForActivityResult
        val observaciones = data.getStringExtra(RecepcionesPendientesActivity.EXTRA_RESULT_OBSERVACIONES)
        recibirLote(loteId, observaciones)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ModuleGate.ensureAccess(this, AppModule.RECEPCIONES)) {
            return
        }
        binding = ActivityRecepcionesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        configStore = AppConfigStore(this)
        sessionStore = UserSessionStore(this)

        RecepcionesDrawer.bind(
            activity = this,
            drawerLayout = binding.drawerLayout,
            toolbar = binding.toolbar,
            drawerContent = binding.drawerContent,
            onConsultarRecepciones = { openRecepcionesModal() },
            onConsultarExpediciones = { openExpedicionesModal() },
            onBeforeBack = {
                closeExpedicionesListaIfOpen() || closeRecepcionesListaIfOpen()
            },
        )

        binding.retryButton.setOnClickListener { loadCatalog() }
        binding.createButton.setOnClickListener { createRecepcion() }
        binding.clearButton.setOnClickListener { clearSelection() }
        binding.deleteRecepcionButton.setOnClickListener { confirmDeleteRecepcion() }
        binding.cerrarButton.setOnClickListener { confirmCerrarRecepcion() }
        binding.lotesRefreshButton.setOnClickListener { refreshRecepcion() }
        binding.pendientesButton.setOnClickListener { openPendientes() }
        binding.expedicionSearchButton.setOnClickListener { openExpedicionesModal() }
        binding.recepcionIdInput.setOnEditorActionListener { _, actionId, event ->
            if (isSubmitEditorAction(actionId, event)) {
                lookupRecepcionFromInput()
                true
            } else {
                false
            }
        }
        binding.expedicionIdInput.setOnEditorActionListener { _, actionId, event ->
            if (isSubmitEditorAction(actionId, event)) {
                lookupExpedicionFromInput()
                true
            } else {
                false
            }
        }
        binding.ubicacionClaveInput.setOnEditorActionListener { _, actionId, event ->
            if (isSubmitEditorAction(actionId, event)) {
                submitUbicacionScan()
                true
            } else {
                false
            }
        }
        binding.loteScanInput.setOnEditorActionListener { _, actionId, event ->
            if (isSubmitEditorAction(actionId, event)) {
                submitLoteScan()
                true
            } else {
                false
            }
        }

        updateManagedUi()
        updateActionButtons(busy = false)
        loadCatalog()
    }

    private fun isSubmitEditorAction(actionId: Int, event: KeyEvent?): Boolean {
        val isAction = actionId == EditorInfo.IME_ACTION_SEARCH ||
            actionId == EditorInfo.IME_ACTION_DONE ||
            actionId == EditorInfo.IME_ACTION_GO
        val isEnter = event?.keyCode == KeyEvent.KEYCODE_ENTER &&
            event.action == KeyEvent.ACTION_DOWN
        return isAction || isEnter
    }

    override fun onResume() {
        super.onResume()
        UserSessionBar.bind(binding.userSession)
    }

    override fun onExpedicionSelected(expedicion: Expedicion) {
        if (loadedRecepcion != null) return
        binding.expedicionIdInput.setText(expedicion.id.toString())
        lookupExpedicionById(expedicion.id)
    }

    override fun onRecepcionSelected(recepcion: Recepcion) {
        binding.recepcionIdInput.setText(recepcion.id.toString())
        lookupRecepcionById(recepcion.id)
    }

    // region Overlays

    private fun openExpedicionesModal() {
        if (supportFragmentManager.findFragmentByTag(ExpedicionesListaFragment.TAG) != null) {
            binding.expedicionesListaOverlay.visibility = View.VISIBLE
            return
        }
        binding.expedicionesListaOverlay.visibility = View.VISIBLE
        supportFragmentManager.beginTransaction()
            .replace(
                R.id.expedicionesListaOverlay,
                ExpedicionesListaFragment.newInstanceForEstatusList(
                    ExpedicionEstatusIds.PENDIENTE_RECEPCION,
                    ExpedicionEstatusIds.RECEPCION,
                ),
                ExpedicionesListaFragment.TAG,
            )
            .commit()
    }

    override fun closeExpedicionesLista() {
        supportFragmentManager.findFragmentByTag(ExpedicionesListaFragment.TAG)?.let { fragment ->
            supportFragmentManager.beginTransaction()
                .remove(fragment)
                .commit()
        }
        binding.expedicionesListaOverlay.visibility = View.GONE
    }

    private fun closeExpedicionesListaIfOpen(): Boolean {
        if (binding.expedicionesListaOverlay.visibility != View.VISIBLE) {
            return false
        }
        closeExpedicionesLista()
        return true
    }

    private fun openRecepcionesModal() {
        if (supportFragmentManager.findFragmentByTag(RecepcionesListaFragment.TAG) != null) {
            binding.recepcionesListaOverlay.visibility = View.VISIBLE
            return
        }
        binding.recepcionesListaOverlay.visibility = View.VISIBLE
        supportFragmentManager.beginTransaction()
            .replace(
                R.id.recepcionesListaOverlay,
                RecepcionesListaFragment.newInstance(),
                RecepcionesListaFragment.TAG,
            )
            .commit()
    }

    override fun closeRecepcionesLista() {
        supportFragmentManager.findFragmentByTag(RecepcionesListaFragment.TAG)?.let { fragment ->
            supportFragmentManager.beginTransaction()
                .remove(fragment)
                .commit()
        }
        binding.recepcionesListaOverlay.visibility = View.GONE
    }

    private fun closeRecepcionesListaIfOpen(): Boolean {
        if (binding.recepcionesListaOverlay.visibility != View.VISIBLE) {
            return false
        }
        closeRecepcionesLista()
        return true
    }

    // endregion

    private fun loadCatalog() {
        val config = configStore.load()
        val session = sessionStore.load()
        val credentials = ApiCredentialsResolver.resolve(config, session)
        if (credentials == null) {
            if (config.requiereAuth) {
                startActivity(Intent(this, LoginActivity::class.java))
                finish()
                return
            }
            showError(getString(R.string.recepciones_error_auth))
            return
        }

        showLoading()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val api = PackingTrackerApi(config.serverUrl)
                    val list = api.listUnidadesTransporte(credentials)
                    val ubicacion = session.usuarioUbicacionId?.let { id ->
                        runCatching { api.getUbicacion(credentials, id) }.getOrNull()
                    }
                    list to ubicacion
                }
            }
            result.onSuccess { (list, ubicacion) ->
                unidades = list
                defaultUbicacion = ubicacion
                showWorkspace()
                updateManagedUi()
                updateActionButtons(busy = false)
            }.onFailure { error ->
                showError(mapError(error))
            }
        }
    }

    // region Lookup

    private fun lookupRecepcionFromInput() {
        val raw = binding.recepcionIdInput.text?.toString().orEmpty().trim()
        val id = raw.filter { it.isDigit() }.toIntOrNull()
        if (id == null || id < 1) {
            Toast.makeText(this, R.string.recepciones_recepcion_invalid_id, Toast.LENGTH_SHORT).show()
            return
        }
        binding.recepcionIdInput.setText(id.toString())
        lookupRecepcionById(id)
    }

    private fun lookupRecepcionById(recepcionId: Int) {
        val credentials = resolveCredentials() ?: return
        hideKeyboard()
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    loadFullRecepcion(
                        PackingTrackerApi(configStore.load().serverUrl),
                        credentials,
                        recepcionId,
                    )
                }
            }
            setBusy(false)
            result.onSuccess { loaded ->
                applyRecepcion(loaded)
                Toast.makeText(
                    this@RecepcionesActivity,
                    getString(R.string.recepciones_loaded, loaded.recepcion.id),
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { error ->
                if (error is ApiException &&
                    (error.code == "not_found" || error.httpStatus == 404)
                ) {
                    Toast.makeText(
                        this@RecepcionesActivity,
                        getString(R.string.recepciones_recepcion_not_found, recepcionId),
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    Toast.makeText(this@RecepcionesActivity, mapError(error), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun lookupExpedicionFromInput() {
        if (loadedRecepcion != null) return
        val raw = binding.expedicionIdInput.text?.toString().orEmpty().trim()
        val id = raw.filter { it.isDigit() }.toIntOrNull()
        if (id == null || id < 1) {
            Toast.makeText(this, R.string.recepciones_expedicion_invalid_id, Toast.LENGTH_SHORT).show()
            return
        }
        binding.expedicionIdInput.setText(id.toString())
        lookupExpedicionById(id)
    }

    private fun lookupExpedicionById(expedicionId: Int) {
        val credentials = resolveCredentials() ?: return
        hideKeyboard()
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    PackingTrackerApi(configStore.load().serverUrl)
                        .getExpedicion(credentials, expedicionId)
                }
            }
            setBusy(false)
            result.onSuccess { expedicion ->
                selectedExpedicion = expedicion
                updateManagedUi()
                updateActionButtons(busy = false)
                if (!expedicion.puedeRecibir) {
                    Toast.makeText(
                        this@RecepcionesActivity,
                        getString(R.string.recepciones_expedicion_no_recibible, expedicion.id),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }.onFailure { error ->
                selectedExpedicion = null
                updateManagedUi()
                updateActionButtons(busy = false)
                if (error is ApiException &&
                    (error.code == "not_found" || error.httpStatus == 404)
                ) {
                    Toast.makeText(
                        this@RecepcionesActivity,
                        getString(R.string.recepciones_expedicion_not_found, expedicionId),
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    Toast.makeText(this@RecepcionesActivity, mapError(error), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun loadFullRecepcion(
        api: PackingTrackerApi,
        credentials: ApiCredentials,
        recepcionId: Int,
    ): LoadedRecepcion {
        val recepcion = api.getRecepcion(credentials, recepcionId)
        return loadRecepcionDetails(api, credentials, recepcion)
    }

    private fun loadRecepcionDetails(
        api: PackingTrackerApi,
        credentials: ApiCredentials,
        recepcion: Recepcion,
    ): LoadedRecepcion {
        val expedicion = runCatching {
            api.getExpedicion(credentials, recepcion.idExpedicion)
        }.getOrNull()
        val ubicacion = runCatching {
            api.getUbicacion(credentials, recepcion.ubicacionId)
        }.getOrNull()
        val lotes = mutableListOf<RecepcionLote>()
        var page = 1
        while (true) {
            val paged = api.listRecepcionLotes(
                credentials = credentials,
                idRecepcion = recepcion.id,
                page = page,
                items = LOTES_PAGE_SIZE,
            )
            lotes.addAll(paged.items)
            if (page >= paged.meta.pages || paged.items.isEmpty()) break
            page++
        }
        return LoadedRecepcion(
            recepcion = recepcion,
            expedicion = expedicion,
            ubicacion = ubicacion,
            lotes = lotes,
        )
    }

    private fun applyRecepcion(loaded: LoadedRecepcion) {
        loadedRecepcion = loaded
        selectedExpedicion = loaded.expedicion
        overrideUbicacion = null
        if (binding.recepcionIdInput.text?.toString() != loaded.recepcion.id.toString()) {
            binding.recepcionIdInput.setText(loaded.recepcion.id.toString())
        }
        binding.expedicionIdInput.setText(loaded.recepcion.idExpedicion.toString())
        binding.toolbar.title = getString(R.string.recepciones_list_id, loaded.recepcion.id)
        updateManagedUi()
        updateActionButtons(busy = false)
    }

    // endregion

    // region Create / ubicación

    private fun effectiveUbicacion(): Ubicacion? = overrideUbicacion ?: defaultUbicacion

    private fun submitUbicacionScan() {
        if (loadedRecepcion != null) return
        val clave = binding.ubicacionClaveInput.text?.toString().orEmpty().trim()
        if (clave.isEmpty()) return
        val credentials = resolveCredentials() ?: return
        binding.ubicacionClaveInput.setText("")
        hideKeyboard()
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    PackingTrackerApi(configStore.load().serverUrl)
                        .findUbicacionByCodigo(credentials, clave)
                        ?: throw ApiException(code = "ubicacion_not_found", httpStatus = 404)
                }
            }
            setBusy(false)
            result.onSuccess { ubicacion ->
                overrideUbicacion = ubicacion
                updateManagedUi()
                updateActionButtons(busy = false)
                Toast.makeText(
                    this@RecepcionesActivity,
                    R.string.recepciones_ubicacion_cambiada,
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { error ->
                val message = if (error is ApiException && error.code == "ubicacion_not_found") {
                    getString(R.string.recepciones_ubicacion_not_found, clave)
                } else {
                    mapError(error)
                }
                Toast.makeText(this@RecepcionesActivity, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun createRecepcion() {
        val expedicion = selectedExpedicion
        if (expedicion == null) {
            Toast.makeText(this, R.string.recepciones_expedicion_required, Toast.LENGTH_SHORT).show()
            return
        }
        if (!expedicion.puedeRecibir) {
            Toast.makeText(
                this,
                getString(R.string.recepciones_expedicion_no_recibible, expedicion.id),
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        val session = sessionStore.load()
        if (!session.hasUbicacion) {
            Toast.makeText(this, R.string.error_usuario_sin_ubicacion, Toast.LENGTH_LONG).show()
            return
        }
        val ubicacionId = effectiveUbicacion()?.id ?: session.usuarioUbicacionId ?: return
        val credentials = resolveCredentials() ?: return
        val usuarioId = session.usuarioId
        val request = CreateRecepcionRequest(
            idExpedicion = expedicion.id,
            ubicacionId = ubicacionId,
            usuarioId = usuarioId,
            idOrigenUsuario = if (usuarioId != null) ORIGEN_USUARIO_INTERNO else null,
        )
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val api = PackingTrackerApi(configStore.load().serverUrl)
                    val created = api.createRecepcion(credentials, request)
                    loadRecepcionDetails(api, credentials, created)
                }
            }
            setBusy(false)
            result.onSuccess { loaded ->
                applyRecepcion(loaded)
                Toast.makeText(
                    this@RecepcionesActivity,
                    getString(R.string.recepciones_created_toast, loaded.recepcion.id),
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { error ->
                Toast.makeText(this@RecepcionesActivity, mapError(error), Toast.LENGTH_LONG).show()
            }
        }
    }

    // endregion

    // region Lotes

    private fun submitLoteScan() {
        val loaded = loadedRecepcion ?: return
        if (!loaded.abierta) {
            Toast.makeText(this, R.string.recepciones_error_cerrada, Toast.LENGTH_LONG).show()
            return
        }
        val raw = binding.loteScanInput.text?.toString().orEmpty().trim()
        val loteId = raw.filter { it.isDigit() }.toIntOrNull()
        if (loteId == null || loteId < 1) {
            Toast.makeText(this, R.string.recepciones_lote_invalid, Toast.LENGTH_SHORT).show()
            return
        }
        binding.loteScanInput.setText("")
        showLoteContenidoAndRecibir(loteId)
        binding.loteScanInput.requestFocus()
    }

    private fun openPendientes() {
        val loaded = loadedRecepcion ?: return
        pendientesLauncher.launch(
            RecepcionesPendientesActivity.intent(
                context = this,
                recepcionId = loaded.recepcion.id,
                expedicionId = loaded.recepcion.idExpedicion,
                ubicacionId = loaded.recepcion.ubicacionId,
                ubicacionLabel = loaded.ubicacion?.displayLabel(),
                recepcionAbierta = loaded.abierta,
            ),
        )
    }

    private fun showLoteContenidoAndRecibir(loteId: Int) {
        val credentials = resolveCredentials() ?: return
        val dialogBinding = DialogRecepcionLoteContenidoBinding.inflate(layoutInflater)
        dialogBinding.loteHeaderText.text = getString(R.string.recepciones_contenido_header, loteId)
        dialogBinding.loteTipoText.text = getString(R.string.recepciones_contenido_loading)
        dialogBinding.observacionesSection.visibility = View.VISIBLE

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.recepciones_contenido_dialog_title)
            .setView(dialogBinding.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.recepciones_observaciones_confirm, null)
            .show()

        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val observaciones = dialogBinding.observacionesInput.text?.toString()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            dialog.dismiss()
            recibirLote(loteId, observaciones)
        }

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    LoteRecepcionContenidoLoader.load(
                        api = PackingTrackerApi(configStore.load().serverUrl),
                        credentials = credentials,
                        loteId = loteId,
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
                RecepcionLoteContenidoUi.render(
                    this@RecepcionesActivity,
                    dialogBinding.contenidoList,
                    contenido,
                )
            }.onFailure { error ->
                dialogBinding.loteTipoText.text = mapLoteError(error, loteId)
                dialogBinding.contenidoList.removeAllViews()
            }
        }
    }

    private fun recibirLote(loteId: Int, observaciones: String?) {
        val loaded = loadedRecepcion ?: return
        val credentials = resolveCredentials() ?: return
        val usuarioId = sessionStore.load().usuarioId
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val api = PackingTrackerApi(configStore.load().serverUrl)
                    api.createRecepcionLote(
                        credentials,
                        CreateRecepcionLoteRequest(
                            idRecepcion = loaded.recepcion.id,
                            idLote = loteId,
                            observaciones = observaciones,
                            usuarioId = usuarioId,
                            idOrigenUsuario = if (usuarioId != null) ORIGEN_USUARIO_INTERNO else null,
                        ),
                    )
                    loadRecepcionDetails(api, credentials, loaded.recepcion)
                }
            }
            setBusy(false)
            result.onSuccess { updated ->
                applyRecepcion(updated)
                Toast.makeText(
                    this@RecepcionesActivity,
                    getString(R.string.recepciones_lote_added, loteId),
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { error ->
                Toast.makeText(
                    this@RecepcionesActivity,
                    mapLoteError(error, loteId),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun confirmRemoveLote(lote: RecepcionLote) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.empaque_contenido_delete)
            .setMessage(getString(R.string.recepciones_lote_remove_confirm, lote.idLote))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.empaque_contenido_delete) { _, _ ->
                removeLote(lote)
            }
            .show()
    }

    private fun removeLote(lote: RecepcionLote) {
        val loaded = loadedRecepcion ?: return
        val credentials = resolveCredentials() ?: return
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val api = PackingTrackerApi(configStore.load().serverUrl)
                    api.deleteRecepcionLote(credentials, lote.id)
                    loadRecepcionDetails(api, credentials, loaded.recepcion)
                }
            }
            setBusy(false)
            result.onSuccess { updated ->
                applyRecepcion(updated)
                Toast.makeText(
                    this@RecepcionesActivity,
                    R.string.recepciones_lote_removed,
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { error ->
                Toast.makeText(this@RecepcionesActivity, mapError(error), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun refreshRecepcion() {
        val loaded = loadedRecepcion ?: return
        val credentials = resolveCredentials() ?: return
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    loadFullRecepcion(
                        PackingTrackerApi(configStore.load().serverUrl),
                        credentials,
                        loaded.recepcion.id,
                    )
                }
            }
            setBusy(false)
            result.onSuccess { updated ->
                applyRecepcion(updated)
                Toast.makeText(
                    this@RecepcionesActivity,
                    R.string.empaque_contenido_refreshed,
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { error ->
                Toast.makeText(this@RecepcionesActivity, mapError(error), Toast.LENGTH_LONG).show()
            }
        }
    }

    // endregion

    // region Cerrar / eliminar

    private fun confirmCerrarRecepcion() {
        val loaded = loadedRecepcion ?: return
        if (!loaded.abierta) {
            Toast.makeText(this, R.string.recepciones_cerrar_blocked, Toast.LENGTH_LONG).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.recepciones_cerrar_confirm_title)
            .setMessage(getString(R.string.recepciones_cerrar_confirm_message, loaded.recepcion.id))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.recepciones_cerrar) { _, _ ->
                cerrarRecepcion(loaded)
            }
            .show()
    }

    private fun cerrarRecepcion(loaded: LoadedRecepcion) {
        val credentials = resolveCredentials() ?: return
        val usuarioId = sessionStore.load().usuarioId
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val api = PackingTrackerApi(configStore.load().serverUrl)
                    val updated = api.updateRecepcion(
                        credentials,
                        loaded.recepcion.id,
                        UpdateRecepcionRequest(
                            idExpedicion = loaded.recepcion.idExpedicion,
                            ubicacionId = loaded.recepcion.ubicacionId,
                            fechaCierre = Instant.now().toString(),
                            usuarioId = usuarioId,
                            idOrigenUsuario = if (usuarioId != null) ORIGEN_USUARIO_INTERNO else null,
                        ),
                    )
                    loadRecepcionDetails(api, credentials, updated)
                }
            }
            setBusy(false)
            result.onSuccess { updated ->
                applyRecepcion(updated)
                Toast.makeText(
                    this@RecepcionesActivity,
                    getString(R.string.recepciones_cerrada_toast, updated.recepcion.id),
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { error ->
                Toast.makeText(this@RecepcionesActivity, mapError(error), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmDeleteRecepcion() {
        val loaded = loadedRecepcion ?: return
        if (loaded.lotes.isNotEmpty()) {
            Toast.makeText(this, R.string.recepciones_delete_blocked, Toast.LENGTH_LONG).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.recepciones_delete_confirm_title)
            .setMessage(getString(R.string.recepciones_delete_confirm_message, loaded.recepcion.id))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.recepciones_delete) { _, _ ->
                deleteRecepcion(loaded)
            }
            .show()
    }

    private fun deleteRecepcion(loaded: LoadedRecepcion) {
        val credentials = resolveCredentials() ?: return
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    PackingTrackerApi(configStore.load().serverUrl)
                        .deleteRecepcion(credentials, loaded.recepcion.id)
                }
            }
            setBusy(false)
            result.onSuccess {
                clearManaged()
                Toast.makeText(
                    this@RecepcionesActivity,
                    getString(R.string.recepciones_deleted, loaded.recepcion.id),
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { error ->
                Toast.makeText(this@RecepcionesActivity, mapError(error), Toast.LENGTH_LONG).show()
            }
        }
    }

    // endregion

    // region UI state

    private fun clearSelection() {
        val hasContent = loadedRecepcion != null ||
            selectedExpedicion != null ||
            overrideUbicacion != null ||
            !binding.recepcionIdInput.text.isNullOrBlank() ||
            !binding.expedicionIdInput.text.isNullOrBlank()
        if (!hasContent) return
        clearManaged()
        Toast.makeText(this, R.string.recepciones_selection_cleared, Toast.LENGTH_SHORT).show()
    }

    private fun clearManaged() {
        loadedRecepcion = null
        selectedExpedicion = null
        overrideUbicacion = null
        binding.recepcionIdInput.setText("")
        binding.expedicionIdInput.setText("")
        binding.loteScanInput.setText("")
        binding.ubicacionClaveInput.setText("")
        binding.toolbar.title = getString(R.string.recepciones_nav_create)
        updateManagedUi()
        updateActionButtons(busy = false)
    }

    private fun updateManagedUi() {
        val loaded = loadedRecepcion
        val expedicion = selectedExpedicion

        if (expedicion == null) {
            binding.expedicionInfoText.visibility = View.GONE
        } else {
            val unidadNombre = unidades.firstOrNull { it.id == expedicion.idUnidad }?.displayLabel()
                ?: getString(R.string.embarques_list_unidad_fallback, expedicion.idUnidad)
            binding.expedicionInfoText.text = getString(
                R.string.recepciones_expedicion_info,
                expedicion.id,
                unidadNombre,
                ExpedicionEstatusLabel.of(this, expedicion),
            )
            binding.expedicionInfoText.visibility = View.VISIBLE
        }

        val ubicacion = if (loaded != null) loaded.ubicacion else effectiveUbicacion()
        binding.ubicacionValue.text = ubicacion?.displayLabel()
            ?: loaded?.let {
                getString(R.string.recepciones_ubicacion_fallback, it.recepcion.ubicacionId)
            }
            ?: getString(R.string.recepciones_ubicacion_sin)
        binding.ubicacionClaveInput.visibility = if (loaded == null) View.VISIBLE else View.GONE

        if (loaded == null) {
            binding.recepcionInfoSection.visibility = View.GONE
            binding.loteScanSection.visibility = View.GONE
            binding.lotesSection.visibility = View.GONE
            binding.cerrarButton.visibility = View.GONE
            binding.lotesList.removeAllViews()
            if (!sessionStore.load().hasUbicacion) {
                binding.blockedText.visibility = View.VISIBLE
                binding.blockedText.setText(R.string.error_usuario_sin_ubicacion)
            } else {
                binding.blockedText.visibility = View.GONE
            }
            return
        }

        val unidadNombre = loaded.expedicion?.let { exp ->
            unidades.firstOrNull { it.id == exp.idUnidad }?.displayLabel()
                ?: getString(R.string.embarques_list_unidad_fallback, exp.idUnidad)
        }
        binding.recepcionExpedicionValue.text = if (unidadNombre != null) {
            getString(
                R.string.recepciones_field_expedicion_value,
                loaded.recepcion.idExpedicion,
                unidadNombre,
            )
        } else {
            "#${loaded.recepcion.idExpedicion}"
        }
        binding.recepcionCreadoValue.text = ClientDateTime.format(loaded.recepcion.creadoEn)
        binding.recepcionCierreValue.text = loaded.recepcion.fechaCierre?.let {
            ClientDateTime.format(it)
        } ?: getString(R.string.recepciones_sin_cierre)
        binding.recepcionEstatusText.text = if (loaded.abierta) {
            getString(R.string.recepciones_estatus_abierta)
        } else {
            getString(R.string.recepciones_estatus_cerrada)
        }
        binding.recepcionInfoSection.visibility = View.VISIBLE
        binding.loteScanSection.visibility = if (loaded.abierta) View.VISIBLE else View.GONE
        binding.cerrarButton.visibility = if (loaded.abierta) View.VISIBLE else View.GONE
        renderLotes(loaded)

        if (!loaded.abierta) {
            binding.blockedText.visibility = View.VISIBLE
            binding.blockedText.setText(R.string.recepciones_cerrar_blocked)
        } else if (loaded.lotes.isNotEmpty()) {
            binding.blockedText.visibility = View.VISIBLE
            binding.blockedText.setText(R.string.recepciones_delete_blocked)
        } else {
            binding.blockedText.visibility = View.GONE
        }
    }

    private fun renderLotes(loaded: LoadedRecepcion) {
        binding.lotesSection.visibility = View.VISIBLE
        binding.lotesTitle.text = getString(R.string.recepciones_lotes_title, loaded.lotes.size)
        binding.lotesList.removeAllViews()
        if (loaded.lotes.isEmpty()) {
            binding.lotesEmpty.visibility = View.VISIBLE
            return
        }
        binding.lotesEmpty.visibility = View.GONE
        val inflater = LayoutInflater.from(this)
        loaded.lotes.forEach { lote ->
            val row = ItemLoteContenidoBinding.inflate(inflater, binding.lotesList, false)
            row.contenidoLineText.text = getString(R.string.recepciones_lote_item, lote.idLote)
            if (loaded.abierta) {
                row.contenidoDeleteButton.visibility = View.VISIBLE
                row.contenidoDeleteButton.setOnClickListener { confirmRemoveLote(lote) }
            } else {
                row.contenidoDeleteButton.visibility = View.GONE
            }
            binding.lotesList.addView(row.root)
        }
    }

    private fun updateActionButtons(busy: Boolean) {
        val loaded = loadedRecepcion
        val hasRecepcion = loaded != null
        val hasUbicacion = sessionStore.load().hasUbicacion
        val canCreate = !busy && !hasRecepcion &&
            selectedExpedicion?.puedeRecibir == true &&
            hasUbicacion &&
            effectiveUbicacion() != null
        val canDelete = !busy && hasRecepcion && loaded?.lotes?.isEmpty() == true
        val canClear = !busy && (
            hasRecepcion ||
                selectedExpedicion != null ||
                overrideUbicacion != null ||
                !binding.recepcionIdInput.text.isNullOrBlank() ||
                !binding.expedicionIdInput.text.isNullOrBlank()
            )

        if (hasRecepcion) {
            binding.createButton.visibility = View.GONE
            binding.createButton.isEnabled = false
            binding.deleteRecepcionButton.visibility = View.VISIBLE
            binding.deleteRecepcionButton.isEnabled = canDelete
        } else {
            binding.deleteRecepcionButton.visibility = View.GONE
            binding.deleteRecepcionButton.isEnabled = false
            binding.createButton.visibility = View.VISIBLE
            binding.createButton.isEnabled = canCreate
        }

        binding.recepcionIdInput.isEnabled = !busy
        binding.expedicionIdInput.isEnabled = !busy && !hasRecepcion
        binding.expedicionSearchButton.isEnabled = !busy && !hasRecepcion
        binding.expedicionSearchButton.alpha = if (!busy && !hasRecepcion) 1f else 0.35f
        binding.ubicacionClaveInput.isEnabled = !busy && !hasRecepcion
        binding.clearButton.isEnabled = canClear
        binding.clearButton.alpha = if (canClear) 1f else 0.35f
        binding.createButton.alpha = if (canCreate) 1f else 0.35f
        binding.deleteRecepcionButton.alpha = if (canDelete) 1f else 0.35f

        val canEditAbierta = !busy && loaded?.abierta == true
        binding.loteScanInput.isEnabled = canEditAbierta
        binding.cerrarButton.isEnabled = canEditAbierta
        binding.lotesRefreshButton.isEnabled = !busy && hasRecepcion
        binding.pendientesButton.isEnabled = !busy && hasRecepcion
        binding.pendientesButton.alpha = if (!busy && hasRecepcion) 1f else 0.35f
    }

    private fun resolveCredentials(): ApiCredentials? {
        val credentials = ApiCredentialsResolver.resolve(configStore.load(), sessionStore.load())
        if (credentials == null) {
            Toast.makeText(this, R.string.recepciones_error_auth, Toast.LENGTH_LONG).show()
        }
        return credentials
    }

    private fun setBusy(busy: Boolean) {
        binding.createProgress.visibility = if (busy) View.VISIBLE else View.GONE
        updateActionButtons(busy)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.recepcionIdInput.windowToken, 0)
    }

    private fun showLoading() {
        binding.loadingContainer.visibility = View.VISIBLE
        binding.workspaceContainer.visibility = View.GONE
        binding.errorContainer.visibility = View.GONE
    }

    private fun showWorkspace() {
        binding.loadingContainer.visibility = View.GONE
        binding.workspaceContainer.visibility = View.VISIBLE
        binding.errorContainer.visibility = View.GONE
    }

    private fun showError(message: String) {
        binding.loadingContainer.visibility = View.GONE
        binding.workspaceContainer.visibility = View.GONE
        binding.errorContainer.visibility = View.VISIBLE
        binding.errorMessage.text = message
    }

    // endregion

    // region Errors

    private fun mapError(error: Throwable): String {
        return when (error) {
            is ApiException -> when (error.code) {
                "unauthorized", "invalid_token", "token_expired" ->
                    getString(R.string.recepciones_error_auth)
                "usuario_sin_ubicacion" -> getString(R.string.error_usuario_sin_ubicacion)
                "recepcion_ubicacion_duplicada" ->
                    getString(R.string.recepciones_error_duplicada)
                "destino_no_coincide" ->
                    getString(R.string.recepciones_error_destino_no_coincide)
                "sin_destino" -> getString(R.string.recepciones_error_sin_destino)
                "lote_ya_recibido" -> getString(R.string.recepciones_error_lote_recibido)
                "usuario_suplantado", "auth_required", "forbidden" ->
                    getString(R.string.recepciones_error_auth)
                "recepcion_cerrada" -> getString(R.string.recepciones_error_cerrada)
                "expedicion_no_en_destino" ->
                    getString(R.string.recepciones_error_no_en_destino)
                "record_in_use", "http_409" -> getString(R.string.recepciones_error_in_use)
                else -> getString(R.string.recepciones_error_generic, error.code)
            }
            else -> getString(R.string.recepciones_error_network)
        }
    }

    private fun mapLoteError(error: Throwable, loteId: Int): String {
        return when (error) {
            is ApiException -> when (error.code) {
                "not_found", "http_404" -> getString(R.string.empaque_lote_not_found, loteId)
                "lote_no_en_expedicion" ->
                    getString(R.string.recepciones_error_lote_no_en_expedicion, loteId)
                else -> mapError(error)
            }
            else -> getString(R.string.recepciones_error_network)
        }
    }

    // endregion

    private data class LoadedRecepcion(
        val recepcion: Recepcion,
        val expedicion: Expedicion?,
        val ubicacion: Ubicacion?,
        val lotes: List<RecepcionLote>,
    ) {
        val abierta: Boolean
            get() = recepcion.abierta
    }

    companion object {
        private const val ORIGEN_USUARIO_INTERNO = 1
        private const val LOTES_PAGE_SIZE = 100
    }
}
