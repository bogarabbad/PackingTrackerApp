package com.packingtracker.app.recepciones

import android.content.Context
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.packingtracker.app.R
import com.packingtracker.app.api.ApiCredentials
import com.packingtracker.app.api.ApiCredentialsResolver
import com.packingtracker.app.api.ApiException
import com.packingtracker.app.api.PackingTrackerApi
import com.packingtracker.app.api.PageMeta
import com.packingtracker.app.api.PagedResult
import com.packingtracker.app.api.Recepcion
import com.packingtracker.app.api.Ubicacion
import com.packingtracker.app.auth.UserSessionStore
import com.packingtracker.app.config.AppConfigStore
import com.packingtracker.app.databinding.DialogRecepcionesListaBinding
import com.packingtracker.app.databinding.ItemRecepcionBinding
import com.packingtracker.app.ui.ClientDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RecepcionesListaFragment : Fragment() {
    fun interface Listener {
        fun onRecepcionSelected(recepcion: Recepcion)
    }

    fun interface Host {
        fun closeRecepcionesLista()
    }

    private var _binding: DialogRecepcionesListaBinding? = null
    private val binding get() = _binding!!

    private lateinit var configStore: AppConfigStore
    private lateinit var sessionStore: UserSessionStore
    private var listener: Listener? = null
    private var host: Host? = null

    private val adapter = RecepcionesAdapter { row ->
        listener?.onRecepcionSelected(row.recepcion)
        host?.closeRecepcionesLista()
    }
    private val ubicacionesById = mutableMapOf<Int, Ubicacion?>()
    private var selectedSoloMiUbicacion = false
    private var selectedAbierta: Boolean? = null
    private var suppressUbicacionCallback = false
    private var suppressEstadoCallback = false
    private var currentPage = 1
    private var totalPages = 1
    private var totalItems = 0

    override fun onAttach(context: Context) {
        super.onAttach(context)
        listener = parentFragment as? Listener ?: context as? Listener
        host = parentFragment as? Host ?: context as? Host
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = DialogRecepcionesListaBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        configStore = AppConfigStore(requireContext())
        sessionStore = UserSessionStore(requireContext())

        binding.closeButton.setOnClickListener { host?.closeRecepcionesLista() }
        binding.recepcionesRecycler.layoutManager = LinearLayoutManager(requireContext())
        binding.recepcionesRecycler.adapter = adapter
        binding.recepcionesRecycler.addItemDecoration(
            DividerItemDecoration(requireContext(), DividerItemDecoration.VERTICAL),
        )
        binding.retryButton.setOnClickListener { loadPage(currentPage) }
        binding.prevPageButton.setOnClickListener {
            if (currentPage > 1) loadPage(currentPage - 1)
        }
        binding.nextPageButton.setOnClickListener {
            if (currentPage < totalPages) loadPage(currentPage + 1)
        }
        binding.filterSearchButton.setOnClickListener { applyFilters() }
        val submitListener = { actionId: Int, event: KeyEvent? ->
            val isSearch = actionId == EditorInfo.IME_ACTION_SEARCH ||
                actionId == EditorInfo.IME_ACTION_DONE
            val isEnter = event?.keyCode == KeyEvent.KEYCODE_ENTER &&
                event.action == KeyEvent.ACTION_DOWN
            if (isSearch || isEnter) {
                applyFilters()
                true
            } else {
                false
            }
        }
        binding.filterIdInput.setOnEditorActionListener { _, actionId, event ->
            submitListener(actionId, event)
        }
        binding.filterExpedicionInput.setOnEditorActionListener { _, actionId, event ->
            submitListener(actionId, event)
        }
        binding.filterUbicacionSpinner.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long,
                ) {
                    if (suppressUbicacionCallback) return
                    val solo = position == 1
                    if (solo == selectedSoloMiUbicacion) return
                    selectedSoloMiUbicacion = solo
                    loadPage(1)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        binding.filterEstadoSpinner.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long,
                ) {
                    if (suppressEstadoCallback) return
                    val newValue = when (position) {
                        1 -> true
                        2 -> false
                        else -> null
                    }
                    if (newValue == selectedAbierta) return
                    selectedAbierta = newValue
                    loadPage(1)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }

        setupUbicacionSpinner()
        setupEstadoSpinner()
        loadPage(1)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    override fun onDetach() {
        super.onDetach()
        listener = null
        host = null
    }

    private fun applyFilters() {
        hideKeyboard()
        val idRaw = binding.filterIdInput.text?.toString().orEmpty().trim()
        if (idRaw.isNotEmpty()) {
            val id = idRaw.filter { it.isDigit() }.toIntOrNull()
            if (id == null || id < 1) {
                invalidFilterToast()
                return
            }
            binding.filterIdInput.setText(id.toString())
        }
        val expRaw = binding.filterExpedicionInput.text?.toString().orEmpty().trim()
        if (expRaw.isNotEmpty()) {
            val id = expRaw.filter { it.isDigit() }.toIntOrNull()
            if (id == null || id < 1) {
                invalidFilterToast()
                return
            }
            binding.filterExpedicionInput.setText(id.toString())
        }
        loadPage(1)
    }

    private fun invalidFilterToast() {
        Toast.makeText(
            requireContext(),
            R.string.recepciones_list_filter_invalid_id,
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun filterValue(input: android.widget.EditText): Int? {
        val raw = input.text?.toString().orEmpty().trim()
        if (raw.isEmpty()) return null
        return raw.filter { it.isDigit() }.toIntOrNull()?.takeIf { it >= 1 }
    }

    private fun loadPage(page: Int) {
        val config = configStore.load()
        val session = sessionStore.load()
        val credentials = ApiCredentialsResolver.resolve(config, session)
        if (credentials == null) {
            showError(getString(R.string.recepciones_error_auth))
            return
        }

        val filterId = filterValue(binding.filterIdInput)
        val filterExpedicionId = filterValue(binding.filterExpedicionInput)
        val filterUbicacionId = if (selectedSoloMiUbicacion) session.usuarioUbicacionId else null
        val filterAbierta = selectedAbierta
        showLoading()
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val api = PackingTrackerApi(config.serverUrl)
                    val paged = if (filterId != null) {
                        lookupRecepcion(
                            api,
                            credentials,
                            filterId,
                            filterExpedicionId,
                            filterUbicacionId,
                        )
                    } else {
                        api.listRecepciones(
                            credentials = credentials,
                            page = page,
                            items = PAGE_SIZE,
                            idExpedicion = filterExpedicionId,
                            ubicacionId = filterUbicacionId,
                        )
                    }
                    // La API no filtra por estado; se aplica sobre la página cargada.
                    val items = if (filterAbierta == null) {
                        paged.items
                    } else {
                        paged.items.filter { it.abierta == filterAbierta }
                    }
                    items.map { it.ubicacionId }.distinct().forEach { id ->
                        if (!ubicacionesById.containsKey(id)) {
                            ubicacionesById[id] =
                                runCatching { api.getUbicacion(credentials, id) }.getOrNull()
                        }
                    }
                    PagedResult(items = items, meta = paged.meta)
                }
            }

            if (!isAdded || _binding == null) return@launch

            result.onSuccess { paged ->
                currentPage = paged.meta.page
                totalPages = paged.meta.pages.coerceAtLeast(if (paged.items.isEmpty()) 0 else 1)
                totalItems = paged.meta.total
                if (paged.items.isEmpty() && currentPage <= 1) {
                    adapter.submit(emptyList())
                    showEmpty()
                } else {
                    adapter.submit(
                        paged.items.map { recepcion ->
                            RecepcionRow(
                                recepcion = recepcion,
                                expedicionText = getString(
                                    R.string.recepciones_list_expedicion,
                                    recepcion.idExpedicion,
                                    ubicacionesById[recepcion.ubicacionId]?.displayLabel()
                                        ?: getString(
                                            R.string.recepciones_ubicacion_fallback,
                                            recepcion.ubicacionId,
                                        ),
                                ),
                                meta = buildMeta(recepcion),
                            )
                        },
                    )
                    binding.pageInfoText.text = getString(
                        R.string.recepciones_list_page_info,
                        currentPage,
                        totalPages.coerceAtLeast(1),
                        totalItems,
                    )
                    binding.prevPageButton.isEnabled = currentPage > 1 && filterId == null
                    binding.nextPageButton.isEnabled = currentPage < totalPages && filterId == null
                    showContent()
                }
            }.onFailure { error ->
                showError(mapError(error))
            }
        }
    }

    private fun lookupRecepcion(
        api: PackingTrackerApi,
        credentials: ApiCredentials,
        recepcionId: Int,
        filterExpedicionId: Int?,
        filterUbicacionId: Int?,
    ): PagedResult<Recepcion> {
        val recepcion = try {
            api.getRecepcion(credentials, recepcionId)
        } catch (error: ApiException) {
            if (error.code == "not_found" || error.httpStatus == 404) {
                return emptyPage()
            }
            throw error
        }
        if (filterExpedicionId != null && recepcion.idExpedicion != filterExpedicionId) {
            return emptyPage()
        }
        if (filterUbicacionId != null && recepcion.ubicacionId != filterUbicacionId) {
            return emptyPage()
        }
        return PagedResult(
            items = listOf(recepcion),
            meta = PageMeta(page = 1, items = 1, total = 1, pages = 1),
        )
    }

    private fun emptyPage(): PagedResult<Recepcion> {
        return PagedResult(
            items = emptyList(),
            meta = PageMeta(page = 1, items = PAGE_SIZE, total = 0, pages = 0),
        )
    }

    private fun setupUbicacionSpinner() {
        val hasUbicacion = sessionStore.load().hasUbicacion
        if (!hasUbicacion) {
            binding.filterUbicacionSpinner.visibility = View.GONE
            return
        }
        val labels = listOf(
            getString(R.string.recepciones_list_filter_ubicacion_all),
            getString(R.string.recepciones_list_filter_ubicacion_mia),
        )
        suppressUbicacionCallback = true
        binding.filterUbicacionSpinner.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            labels,
        )
        binding.filterUbicacionSpinner.setSelection(if (selectedSoloMiUbicacion) 1 else 0, false)
        suppressUbicacionCallback = false
    }

    private fun setupEstadoSpinner() {
        val labels = listOf(
            getString(R.string.recepciones_list_filter_estado_all),
            getString(R.string.recepciones_list_filter_estado_abiertas),
            getString(R.string.recepciones_list_filter_estado_cerradas),
        )
        suppressEstadoCallback = true
        binding.filterEstadoSpinner.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            labels,
        )
        val selectedIndex = when (selectedAbierta) {
            true -> 1
            false -> 2
            null -> 0
        }
        binding.filterEstadoSpinner.setSelection(selectedIndex, false)
        suppressEstadoCallback = false
    }

    private fun buildMeta(recepcion: Recepcion): String {
        val estado = if (recepcion.abierta) {
            getString(R.string.recepciones_estatus_abierta)
        } else {
            getString(R.string.recepciones_estatus_cerrada)
        }
        return getString(
            R.string.recepciones_list_meta,
            estado,
            ClientDateTime.format(recepcion.creadoEn),
        )
    }

    private fun hideKeyboard() {
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.filterIdInput.windowToken, 0)
    }

    private fun showLoading() {
        binding.loadingContainer.visibility = View.VISIBLE
        binding.contentContainer.visibility = View.GONE
        binding.emptyContainer.visibility = View.GONE
        binding.errorContainer.visibility = View.GONE
    }

    private fun showContent() {
        binding.loadingContainer.visibility = View.GONE
        binding.contentContainer.visibility = View.VISIBLE
        binding.emptyContainer.visibility = View.GONE
        binding.errorContainer.visibility = View.GONE
    }

    private fun showEmpty() {
        binding.loadingContainer.visibility = View.GONE
        binding.contentContainer.visibility = View.GONE
        binding.emptyContainer.visibility = View.VISIBLE
        binding.errorContainer.visibility = View.GONE
    }

    private fun showError(message: String) {
        binding.loadingContainer.visibility = View.GONE
        binding.contentContainer.visibility = View.GONE
        binding.emptyContainer.visibility = View.GONE
        binding.errorContainer.visibility = View.VISIBLE
        binding.errorMessage.text = message
    }

    private fun mapError(error: Throwable): String {
        return when (error) {
            is ApiException -> when (error.code) {
                "unauthorized", "invalid_token", "token_expired" ->
                    getString(R.string.recepciones_error_auth)
                else -> getString(R.string.recepciones_error_generic, error.code)
            }
            else -> getString(R.string.recepciones_error_network)
        }
    }

    private data class RecepcionRow(
        val recepcion: Recepcion,
        val expedicionText: String,
        val meta: String,
    )

    private class RecepcionesAdapter(
        private val onClick: (RecepcionRow) -> Unit,
    ) : RecyclerView.Adapter<RecepcionesAdapter.Holder>() {
        private val rows = mutableListOf<RecepcionRow>()

        fun submit(items: List<RecepcionRow>) {
            rows.clear()
            rows.addAll(items)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val binding = ItemRecepcionBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false,
            )
            return Holder(binding, onClick)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(rows[position])
        }

        override fun getItemCount(): Int = rows.size

        class Holder(
            private val binding: ItemRecepcionBinding,
            private val onClick: (RecepcionRow) -> Unit,
        ) : RecyclerView.ViewHolder(binding.root) {
            fun bind(row: RecepcionRow) {
                binding.recepcionIdText.text = binding.root.context.getString(
                    R.string.recepciones_list_id,
                    row.recepcion.id,
                )
                binding.recepcionExpedicionText.text = row.expedicionText
                binding.recepcionMetaText.text = row.meta
                binding.root.setOnClickListener { onClick(row) }
            }
        }
    }

    companion object {
        const val TAG = "RecepcionesListaOverlay"
        private const val PAGE_SIZE = 20

        fun newInstance(): RecepcionesListaFragment = RecepcionesListaFragment()
    }
}
