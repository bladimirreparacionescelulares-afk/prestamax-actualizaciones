package com.vitrinapos.data

import com.vitrinapos.db.Product
import com.vitrinapos.labels.Codes

/**
 * "No conozco este código" (Vender): se escaneó un código que no es de ningún producto y la persona elige cuál de sus
 * productos es. El código queda guardado en ese producto y la próxima vez entra directo.
 *
 * - Sin código, o con el código interno que le puso el programa para su etiqueta (200…): el escaneado pasa a ser su código
 *   (el interno se queda como otro código, así las etiquetas ya impresas siguen sirviendo).
 * - Con un código de barras de verdad: el nuevo se agrega como otro código (los dos sirven), nunca se borra el que tenía.
 */
object CodeLink {
    /** Cómo quedan los códigos del producto. [changed] = false si ya lo tenía. */
    data class Result(val code: String, val altCodes: String, val changed: Boolean, val asExtra: Boolean)

    /** El código interno de 13 números que el programa pone a los productos sin código (empieza en 200, solo para la tienda). */
    fun isInternal(code: String): Boolean = code.trim().let { it.startsWith("200") && Codes.isEan13(it) }

    /** ¿Todavía no tiene código de barras? (sin código o solo con el interno del programa). */
    fun noBarcode(p: Product): Boolean = p.code.isBlank() || isInternal(p.code)

    /** El código de barras que ya tiene (null si no tiene: ver [noBarcode]). */
    fun barcodeOf(p: Product): String? = p.code.trim().takeUnless { noBarcode(p) }

    private fun split(alt: String) = alt.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** ¿El producto ya responde a ese código? */
    fun has(p: Product, code: String): Boolean = code.trim().let { c -> p.code.trim().equals(c, true) || split(p.altCodes).any { it.equals(c, true) } }

    /** Pone [newCode] en un producto con [code] y [altCodes]. */
    fun add(code: String, altCodes: String, newCode: String): Result {
        val c = newCode.trim()
        val alts = split(altCodes)
        if (code.trim().equals(c, true) || alts.any { it.equals(c, true) }) return Result(code, altCodes, changed = false, asExtra = false)
        return when {
            code.isBlank() -> Result(c, altCodes, changed = true, asExtra = false)
            isInternal(code) -> Result(c, (alts + code.trim()).distinctBy { it.lowercase() }.joinToString(","), changed = true, asExtra = false)
            else -> Result(code, (alts + c).joinToString(","), changed = true, asExtra = true)
        }
    }

    /** ¿Sirve como código? (sin espacios ni comas: las comas separan los otros códigos). */
    fun valid(code: String): Boolean = code.trim().let { it.isNotEmpty() && it.length <= 64 && it.none { ch -> ch.isWhitespace() || ch == ',' } }

    /** Lo que se escribió en el buscador de Vender parece un código (y no un nombre): sin espacios, con números, de 4 o más. */
    fun looksLikeCode(text: String): Boolean = text.trim().let { valid(it) && it.length >= 4 && it.count { ch -> ch.isDigit() } >= 3 }

    /** La lista para elegir: primero los que no tienen código de barras, luego los demás; cada grupo por nombre. */
    fun candidates(products: List<Product>, matches: (Product) -> Boolean = { true }): List<Product> =
        products.filter { it.active == 1L && matches(it) }
            .sortedWith(compareBy<Product>({ if (noBarcode(it)) 0 else 1 }, { it.name.lowercase() }, { it.variantName.lowercase() }))
}
