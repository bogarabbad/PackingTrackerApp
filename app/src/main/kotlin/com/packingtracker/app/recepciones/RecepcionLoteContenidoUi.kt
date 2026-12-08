package com.packingtracker.app.recepciones

import android.content.Context
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.packingtracker.app.R
import com.packingtracker.app.api.LoteProducto
import com.packingtracker.app.databinding.ItemLoteArbolBinding
import com.packingtracker.app.databinding.ItemLoteDetalleLineaBinding
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

object RecepcionLoteContenidoUi {
    private val quantityFormat = DecimalFormat(
        "0.###",
        DecimalFormatSymbols(Locale.US),
    )

    fun render(
        context: Context,
        parent: ViewGroup,
        contenido: LoteRecepcionContenido,
    ) {
        parent.removeAllViews()
        val inflater = LayoutInflater.from(context)
        val raiz = contenido.raiz
        if (raiz.esFinal) {
            addSectionTitle(context, parent, context.getString(R.string.recepciones_contenido_productos_title, raiz.productos.size))
            if (raiz.productos.isEmpty()) {
                addEmpty(context, parent, context.getString(R.string.recepciones_contenido_productos_empty))
            } else {
                raiz.productos.forEach { producto ->
                    addDetalleLine(
                        inflater = inflater,
                        parent = parent,
                        primary = formatProductoLine(context, contenido, producto),
                    )
                }
            }
        } else {
            addSectionTitle(context, parent, context.getString(R.string.recepciones_contenido_arbol_title, countNodos(raiz) - 1))
            if (raiz.hijos.isEmpty()) {
                addEmpty(context, parent, context.getString(R.string.recepciones_contenido_arbol_empty))
            } else {
                raiz.hijos.forEachIndexed { index, hijo ->
                    addArbolNodo(
                        context = context,
                        inflater = inflater,
                        parent = parent,
                        contenido = contenido,
                        nodo = hijo,
                        depth = 0,
                        isLast = index == raiz.hijos.lastIndex,
                    )
                }
            }
        }

        addSectionTitle(context, parent, context.getString(R.string.recepciones_contenido_referencias_title, raiz.referencias.size))
        if (raiz.referencias.isEmpty()) {
            addEmpty(context, parent, context.getString(R.string.recepciones_contenido_referencias_empty))
        } else {
            raiz.referencias.forEach { referencia ->
                val tipo = contenido.referenciasTiposById[referencia.idTipo]
                val tipoLabel = tipo?.nombre?.takeIf { it.isNotBlank() }
                    ?: tipo?.codigo?.takeIf { it.isNotBlank() }
                    ?: "#${referencia.idTipo}"
                addDetalleLine(
                    inflater = inflater,
                    parent = parent,
                    primary = context.getString(
                        R.string.recepciones_contenido_referencia_line,
                        tipoLabel,
                        referencia.referencia,
                    ),
                    secondary = referencia.descripcion?.takeIf { it.isNotBlank() },
                )
            }
        }
    }

    private fun addArbolNodo(
        context: Context,
        inflater: LayoutInflater,
        parent: ViewGroup,
        contenido: LoteRecepcionContenido,
        nodo: LoteArbolNodo,
        depth: Int,
        isLast: Boolean,
    ) {
        val row = ItemLoteArbolBinding.inflate(inflater, parent, false)
        val indentPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            (depth * 16).toFloat(),
            context.resources.displayMetrics,
        ).toInt()
        row.arbolIndent.layoutParams = LinearLayout.LayoutParams(indentPx, 1)
        row.arbolPrefixText.text = if (isLast) "└ " else "├ "
        val kind = if (nodo.esFinal) {
            context.getString(R.string.recepciones_contenido_kind_final)
        } else {
            context.getString(R.string.recepciones_contenido_kind_agrupador)
        }
        row.arbolLineText.text = context.getString(
            R.string.recepciones_contenido_arbol_line,
            nodo.lote.id,
            nodo.tipoNombre,
            kind,
        )
        parent.addView(row.root)

        if (!nodo.esFinal) {
            nodo.hijos.forEachIndexed { index, hijo ->
                addArbolNodo(
                    context = context,
                    inflater = inflater,
                    parent = parent,
                    contenido = contenido,
                    nodo = hijo,
                    depth = depth + 1,
                    isLast = index == nodo.hijos.lastIndex,
                )
            }
            return
        }

        nodo.productos.forEach { producto ->
            addArbolLeafDetail(
                context = context,
                inflater = inflater,
                parent = parent,
                depth = depth + 1,
                text = formatProductoLine(context, contenido, producto),
            )
        }
        nodo.referencias.forEach { referencia ->
            addArbolLeafDetail(
                context = context,
                inflater = inflater,
                parent = parent,
                depth = depth + 1,
                text = context.getString(
                    R.string.recepciones_contenido_referencia_short,
                    referencia.referencia,
                ),
            )
        }
    }

    private fun formatProductoLine(
        context: Context,
        contenido: LoteRecepcionContenido,
        producto: LoteProducto,
    ): String {
        val unidad = contenido.unidadesById[producto.idUnidad]
        val unidadLabel = unidad?.codigo?.takeIf { it.isNotBlank() }
            ?: unidad?.nombre?.takeIf { it.isNotBlank() }
            ?: "#${producto.idUnidad}"
        val packing = producto.idLoteReferencia?.let { id ->
            findReferenciaLabel(contenido, producto.idLote, id)
        }
        return if (packing.isNullOrBlank()) {
            context.getString(
                R.string.recepciones_contenido_producto_line,
                producto.claveProducto,
                quantityFormat.format(producto.cantidad),
                unidadLabel,
            )
        } else {
            context.getString(
                R.string.recepciones_contenido_producto_line_packing,
                producto.claveProducto,
                quantityFormat.format(producto.cantidad),
                unidadLabel,
                packing,
            )
        }
    }

    private fun findReferenciaLabel(
        contenido: LoteRecepcionContenido,
        loteId: Int,
        referenciaId: Int,
    ): String? {
        fun search(nodo: LoteArbolNodo): String? {
            if (nodo.lote.id == loteId) {
                val referencia = nodo.referencias.firstOrNull { it.id == referenciaId }
                if (referencia != null) {
                    return referencia.referencia
                }
            }
            nodo.hijos.forEach { hijo ->
                search(hijo)?.let { return it }
            }
            return null
        }
        return search(contenido.raiz)
    }

    private fun addArbolLeafDetail(
        context: Context,
        inflater: LayoutInflater,
        parent: ViewGroup,
        depth: Int,
        text: String,
    ) {
        val row = ItemLoteArbolBinding.inflate(inflater, parent, false)
        val indentPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            (depth * 16).toFloat(),
            context.resources.displayMetrics,
        ).toInt()
        row.arbolIndent.layoutParams = LinearLayout.LayoutParams(indentPx, 1)
        row.arbolPrefixText.text = "· "
        row.arbolLineText.setTypeface(row.arbolLineText.typeface, android.graphics.Typeface.NORMAL)
        row.arbolLineText.text = text
        parent.addView(row.root)
    }

    private fun countNodos(nodo: LoteArbolNodo): Int {
        return 1 + nodo.hijos.sumOf { countNodos(it) }
    }

    private fun addSectionTitle(context: Context, parent: ViewGroup, text: String) {
        val view = android.widget.TextView(context).apply {
            this.text = text
            setTextColor(context.getColor(R.color.on_surface_variant))
            textSize = 12f
            setPadding(0, dp(context, 10), 0, dp(context, 2))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        parent.addView(view)
    }

    private fun addEmpty(context: Context, parent: ViewGroup, text: String) {
        val view = android.widget.TextView(context).apply {
            this.text = text
            setTextColor(context.getColor(R.color.on_surface_variant))
            textSize = 12f
            setPadding(dp(context, 8), 0, 0, 0)
        }
        parent.addView(view)
    }

    private fun addDetalleLine(
        inflater: LayoutInflater,
        parent: ViewGroup,
        primary: String,
        secondary: String? = null,
    ) {
        val row = ItemLoteDetalleLineaBinding.inflate(inflater, parent, false)
        row.detallePrimaryText.text = primary
        if (secondary.isNullOrBlank()) {
            row.detalleSecondaryText.visibility = View.GONE
        } else {
            row.detalleSecondaryText.visibility = View.VISIBLE
            row.detalleSecondaryText.text = secondary
        }
        parent.addView(row.root)
    }

    private fun dp(context: Context, value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics,
        ).toInt()
    }
}
