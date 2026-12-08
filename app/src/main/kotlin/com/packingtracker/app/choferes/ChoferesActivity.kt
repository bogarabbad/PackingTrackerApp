package com.packingtracker.app.choferes

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.packingtracker.app.R
import com.packingtracker.app.api.ApiCredentials
import com.packingtracker.app.api.ApiCredentialsResolver
import com.packingtracker.app.api.ApiException
import com.packingtracker.app.api.Expedicion
import com.packingtracker.app.api.ExpedicionCarga
import com.packingtracker.app.api.ExpedicionEstatusIds
import com.packingtracker.app.api.PackingTrackerApi
import com.packingtracker.app.api.Ubicacion
import com.packingtracker.app.api.UnidadTransporte
import com.packingtracker.app.auth.AppModule
import com.packingtracker.app.auth.ModuleGate
import com.packingtracker.app.auth.UserSessionStore
import com.packingtracker.app.config.AppConfigStore
import com.packingtracker.app.databinding.ActivityChoferesBinding
import com.packingtracker.app.embarques.ExpedicionEstatusLabel
import com.packingtracker.app.embarques.ExpedicionesListaFragment
import com.packingtracker.app.login.LoginActivity
import com.packingtracker.app.ui.ClientDateTime
import com.packingtracker.app.ui.UserSessionBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChoferesActivity :
    AppCompatActivity(),
    ExpedicionesListaFragment.Listener,
    ExpedicionesListaFragment.Host {

    private lateinit var binding: ActivityChoferesBinding
    private lateinit var configStore: AppConfigStore
    private lateinit var sessionStore: UserSessionStore

    private var unidadesById: Map<Int, UnidadTransporte> = emptyMap()
    private var loaded: LoadedExpedicion? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ModuleGate.ensureAccess(this, AppModule.CHOFERES)) {
            return
        }
        binding = ActivityChoferesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        configStore = AppConfigStore(this)
        sessionStore = UserSessionStore(this)

        ChoferesDrawer.bind(
            activity = this,
            drawerLayout = binding.drawerLayout,
            toolbar = binding.toolbar,
            drawerContent = binding.drawerContent,
            onConsultarExpediciones = { openExpedicionesModal() },
            onBeforeBack = { closeExpedicionesListaIfOpen() },
        )

        binding.retryButton.setOnClickListener { loadCatalog() }
        binding.clearButton.setOnClickListener { clearSelection() }
        binding.iniciarButton.setOnClickListener { confirmIniciar() }
        binding.llegarButton.setOnClickListener { confirmLlegar() }
        binding.salirButton.setOnClickListener { confirmSalir() }
        binding.expedicionSearchButton.setOnClickListener { openExpedicionesModal() }
        binding.expedicionIdInput.setOnEditorActionListener { _, actionId, event ->
            if (isSubmitEditorAction(actionId, event)) {
                lookupExpedicionFromInput()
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
        binding.expedicionIdInput.setText(expedicion.id.toString())
        lookupExpedicionById(expedicion.id)
    }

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
                    ExpedicionEstatusIds.CERRADO,
                    ExpedicionEstatusIds.TRANSITO,
                    ExpedicionEstatusIds.PENDIENTE_RECEPCION,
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

    private fun loadCatalog() {
        val credentials = resolveCredentials() ?: return
        showLoading()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val api = PackingTrackerApi(configStore.load().serverUrl)
                    api.listUnidadesTransporte(credentials).associateBy { it.id }
                }
            }
            result.onSuccess { map ->
                unidadesById = map
                showWorkspace()
            }.onFailure { error ->
                showError(mapError(error))
            }
        }
    }

    private fun lookupExpedicionFromInput() {
        hideKeyboard()
        val raw = binding.expedicionIdInput.text?.toString().orEmpty().trim()
        val id = raw.filter { it.isDigit() }.toIntOrNull()
        if (id == null || id < 1) {
            Toast.makeText(this, R.string.choferes_expedicion_invalid_id, Toast.LENGTH_SHORT).show()
            return
        }
        binding.expedicionIdInput.setText(id.toString())
        lookupExpedicionById(id)
    }

    private fun lookupExpedicionById(id: Int) {
        val credentials = resolveCredentials() ?: return
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val api = PackingTrackerApi(configStore.load().serverUrl)
                    loadSnapshot(api, credentials, id)
                }
            }
            setBusy(false)
            result.onSuccess { snapshot ->
                applySnapshot(snapshot)
                Toast.makeText(
                    this@ChoferesActivity,
                    getString(R.string.choferes_loaded, snapshot.carga.expedicion.id),
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { error ->
                Toast.makeText(this@ChoferesActivity, mapLookupError(error, id), Toast.LENGTH_LONG)
                    .show()
            }
        }
    }

    private fun loadSnapshot(
        api: PackingTrackerApi,
        credentials: ApiCredentials,
        id: Int,
    ): LoadedExpedicion {
        val carga = api.getExpedicionCarga(credentials, id)
        val unidad = unidadesById[carga.expedicion.idUnidad]
            ?: api.listUnidadesTransporte(credentials)
                .also { list -> unidadesById = list.associateBy { it.id } }
                .firstOrNull { it.id == carga.expedicion.idUnidad }
        val salida = carga.expedicion.ubicacionSalidaId?.let { ubicacionId ->
            runCatching { api.getUbicacion(credentials, ubicacionId) }.getOrNull()
        }
        return LoadedExpedicion(
            carga = carga,
            unidad = unidad,
            ubicacionSalida = salida,
        )
    }

    private fun applySnapshot(snapshot: LoadedExpedicion) {
        loaded = snapshot
        val expedicion = snapshot.carga.expedicion
        binding.expedicionIdInput.setText(expedicion.id.toString())
        binding.toolbar.title = getString(R.string.choferes_toolbar_id, expedicion.id)
        binding.unidadValue.text = snapshot.unidad?.displayLabel()
            ?: getString(R.string.choferes_unidad_fallback, expedicion.idUnidad)
        binding.salidaValue.text = when {
            snapshot.ubicacionSalida != null ->
                getString(R.string.choferes_salida_value, snapshot.ubicacionSalida.displayLabel())
            expedicion.ubicacionSalidaId != null ->
                getString(R.string.choferes_salida_fallback, expedicion.ubicacionSalidaId)
            else -> getString(R.string.choferes_salida_sin)
        }
        binding.cierreValue.text = getString(
            R.string.choferes_cierre_value,
            expedicion.fechaCierre?.let { ClientDateTime.format(it) }
                ?: getString(R.string.choferes_cierre_sin),
        )
        binding.resumenValue.text = getString(
            R.string.choferes_resumen_value,
            snapshot.carga.resumen.lotes,
            snapshot.carga.resumen.productos,
        )
        val session = sessionStore.load()
        binding.choferValue.text = when {
            expedicion.choferUsuarioId == null -> getString(R.string.choferes_chofer_sin)
            session.usuarioId != null && session.usuarioId == expedicion.choferUsuarioId ->
                getString(R.string.choferes_chofer_yo, expedicion.choferUsuarioId)
            else -> getString(R.string.choferes_chofer_value, expedicion.choferUsuarioId)
        }
        binding.estatusText.text = ExpedicionEstatusLabel.of(this, expedicion)
        updateManagedUi()
        updateActionButtons(busy = false)
    }

    private fun confirmIniciar() {
        val current = loaded ?: return
        if (!current.carga.expedicion.puedeIniciar) {
            Toast.makeText(this, R.string.choferes_error_no_iniciable, Toast.LENGTH_LONG).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.choferes_iniciar_confirm_title)
            .setMessage(
                getString(
                    R.string.choferes_iniciar_confirm_message,
                    current.carga.expedicion.id,
                ),
            )
            .setNegativeButton(R.string.choferes_cancel, null)
            .setPositiveButton(R.string.choferes_iniciar_button) { _, _ -> iniciarViaje() }
            .show()
    }

    private fun iniciarViaje() {
        val current = loaded ?: return
        val credentials = resolveCredentials() ?: return
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val api = PackingTrackerApi(configStore.load().serverUrl)
                    api.iniciarExpedicion(credentials, current.carga.expedicion.id)
                    loadSnapshot(api, credentials, current.carga.expedicion.id)
                }
            }
            setBusy(false)
            result.onSuccess { snapshot ->
                applySnapshot(snapshot)
                Toast.makeText(
                    this@ChoferesActivity,
                    getString(R.string.choferes_iniciada_toast, snapshot.carga.expedicion.id),
                    Toast.LENGTH_LONG,
                ).show()
            }.onFailure { error ->
                Toast.makeText(this@ChoferesActivity, mapError(error), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmLlegar() {
        val current = loaded ?: return
        if (!current.carga.expedicion.puedeLlegar) {
            Toast.makeText(this, R.string.choferes_error_no_llegable, Toast.LENGTH_LONG).show()
            return
        }
        if (!sessionStore.load().canManageExpedicionTransito(current.carga.expedicion.choferUsuarioId)) {
            Toast.makeText(this, R.string.choferes_error_otro_chofer, Toast.LENGTH_LONG).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.choferes_llegar_confirm_title)
            .setMessage(
                getString(
                    R.string.choferes_llegar_confirm_message,
                    current.carga.expedicion.id,
                ),
            )
            .setNegativeButton(R.string.choferes_cancel, null)
            .setPositiveButton(R.string.choferes_llegar_button) { _, _ -> llegarDestino() }
            .show()
    }

    private fun llegarDestino() {
        val current = loaded ?: return
        val credentials = resolveCredentials() ?: return
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val api = PackingTrackerApi(configStore.load().serverUrl)
                    api.llegarExpedicion(credentials, current.carga.expedicion.id)
                    loadSnapshot(api, credentials, current.carga.expedicion.id)
                }
            }
            setBusy(false)
            result.onSuccess { snapshot ->
                applySnapshot(snapshot)
                Toast.makeText(
                    this@ChoferesActivity,
                    getString(R.string.choferes_llegada_toast, snapshot.carga.expedicion.id),
                    Toast.LENGTH_LONG,
                ).show()
            }.onFailure { error ->
                Toast.makeText(this@ChoferesActivity, mapError(error), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmSalir() {
        val current = loaded ?: return
        if (!current.carga.expedicion.puedeSalir) {
            Toast.makeText(this, R.string.choferes_error_no_salible, Toast.LENGTH_LONG).show()
            return
        }
        if (!sessionStore.load().canManageExpedicionTransito(current.carga.expedicion.choferUsuarioId)) {
            Toast.makeText(this, R.string.choferes_error_otro_chofer, Toast.LENGTH_LONG).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.choferes_salir_confirm_title)
            .setMessage(
                getString(
                    R.string.choferes_salir_confirm_message,
                    current.carga.expedicion.id,
                ),
            )
            .setNegativeButton(R.string.choferes_cancel, null)
            .setPositiveButton(R.string.choferes_salir_button) { _, _ -> salirDestino() }
            .show()
    }

    private fun salirDestino() {
        val current = loaded ?: return
        val credentials = resolveCredentials() ?: return
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val api = PackingTrackerApi(configStore.load().serverUrl)
                    api.salirExpedicion(credentials, current.carga.expedicion.id)
                    loadSnapshot(api, credentials, current.carga.expedicion.id)
                }
            }
            setBusy(false)
            result.onSuccess { snapshot ->
                applySnapshot(snapshot)
                Toast.makeText(
                    this@ChoferesActivity,
                    getString(R.string.choferes_salida_toast, snapshot.carga.expedicion.id),
                    Toast.LENGTH_LONG,
                ).show()
            }.onFailure { error ->
                Toast.makeText(this@ChoferesActivity, mapError(error), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun clearSelection() {
        loaded = null
        binding.expedicionIdInput.setText("")
        binding.toolbar.title = getString(R.string.choferes_nav_iniciar)
        updateManagedUi()
        updateActionButtons(busy = false)
    }

    private fun updateManagedUi() {
        val hasLoaded = loaded != null
        binding.detailSection.visibility = if (hasLoaded) View.VISIBLE else View.GONE
        binding.hintText.visibility = if (hasLoaded) View.GONE else View.VISIBLE
    }

    private fun updateActionButtons(busy: Boolean) {
        val hasLoaded = loaded != null
        val expedicion = loaded?.carga?.expedicion
        val session = sessionStore.load()
        val ownsTransito = session.canManageExpedicionTransito(expedicion?.choferUsuarioId)
        val canIniciar = !busy && expedicion?.puedeIniciar == true
        val canLlegar = !busy && expedicion?.puedeLlegar == true && ownsTransito
        val canSalir = !busy && expedicion?.puedeSalir == true && ownsTransito
        binding.clearButton.isEnabled = !busy && hasLoaded
        binding.expedicionSearchButton.isEnabled = !busy
        binding.expedicionIdInput.isEnabled = !busy
        binding.iniciarButton.isEnabled = canIniciar
        binding.iniciarButton.alpha = if (canIniciar) 1f else 0.45f
        binding.llegarButton.isEnabled = canLlegar
        binding.llegarButton.alpha = if (canLlegar) 1f else 0.45f
        binding.salirButton.isEnabled = canSalir
        binding.salirButton.alpha = if (canSalir) 1f else 0.45f
    }

    private fun setBusy(busy: Boolean) {
        updateActionButtons(busy)
    }

    private fun resolveCredentials(): ApiCredentials? {
        val config = configStore.load()
        val session = sessionStore.load()
        val credentials = ApiCredentialsResolver.resolve(config, session)
        if (credentials == null) {
            Toast.makeText(this, R.string.choferes_error_auth, Toast.LENGTH_LONG).show()
            startActivity(Intent(this, LoginActivity::class.java))
            return null
        }
        if (config.requiereAuth && !session.isValid()) {
            Toast.makeText(this, R.string.choferes_error_auth, Toast.LENGTH_LONG).show()
            startActivity(Intent(this, LoginActivity::class.java))
            return null
        }
        return credentials
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.expedicionIdInput.windowToken, 0)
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

    private fun mapLookupError(error: Throwable, id: Int): String {
        return when (error) {
            is ApiException -> when (error.code) {
                "not_found", "http_404" ->
                    getString(R.string.choferes_expedicion_not_found, id)
                else -> mapError(error)
            }
            else -> getString(R.string.choferes_error_network)
        }
    }

    private fun mapError(error: Throwable): String {
        return when (error) {
            is ApiException -> when (error.code) {
                "unauthorized", "invalid_token", "token_expired" ->
                    getString(R.string.choferes_error_auth)
                "auth_required" -> getString(R.string.choferes_error_auth_required)
                "forbidden" -> getString(R.string.choferes_error_auth)
                "expedicion_otro_chofer" -> getString(R.string.choferes_error_otro_chofer)
                "expedicion_no_iniciable" -> getString(R.string.choferes_error_no_iniciable)
                "expedicion_no_llegable" -> getString(R.string.choferes_error_no_llegable)
                "expedicion_no_salible" -> getString(R.string.choferes_error_no_salible)
                "expedicion_recepcion_abierta" ->
                    getString(R.string.choferes_error_recepcion_abierta)
                "expedicion_sin_recepcion" ->
                    getString(R.string.choferes_error_sin_recepcion)
                "expedicion_sin_ubicacion_salida" ->
                    getString(R.string.choferes_error_sin_salida)
                else -> getString(R.string.choferes_error_generic, error.code)
            }
            else -> getString(R.string.choferes_error_network)
        }
    }

    private data class LoadedExpedicion(
        val carga: ExpedicionCarga,
        val unidad: UnidadTransporte?,
        val ubicacionSalida: Ubicacion?,
    )
}
