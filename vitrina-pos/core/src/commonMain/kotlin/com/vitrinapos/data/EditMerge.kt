package com.vitrinapos.data

import com.vitrinapos.db.Client
import com.vitrinapos.db.Product
import kotlinx.serialization.Serializable
import kotlin.math.abs

/**
 * Lo que se veía de un cliente al abrir su ficha (los mismos campos de [Op.SaveClient]). null en los opcionales = la
 * pantalla no los manejaba.
 */
@Serializable
data class ClientWas(
    val name: String = "", val phone: String = "", val email: String = "", val docId: String = "", val address: String = "", val notes: String = "",
    val healthNotes: String? = null, val birthday: String? = null, val wholesale: Boolean? = null,
) {
    companion object {
        /** Lo que tiene el cliente ahora, como lo manda la ficha (el cumpleaños como se escribe: "4/12"). */
        fun of(c: Client) = ClientWas(c.name, c.phone, c.email, c.docId, c.address, c.notes, c.healthNotes, Birthday.input(c.birthday), c.wholesale == 1L)
    }
}

/**
 * Dos equipos cambiando el mismo producto o cliente a la vez (por ejemplo, la computadora cambia el precio mientras el
 * celular cambia el mínimo): cada uno manda lo que se veía al abrir la ficha ([Op.SaveProduct.was], [Op.SaveClient.was]).
 * Al guardar, solo se aplica lo que ese equipo cambió; lo demás queda como está ahora (lo que haya puesto el otro). Si los
 * dos cambiaron el mismo dato, queda el último y se anota en la actividad ("Cambió a la vez en dos equipos"); no se frena
 * nada (vender sigue igual). Lo que esperó en la cola sin internet se junta igual. Sin [Op.SaveProduct.was] (equipos de
 * antes) se guarda todo como siempre.
 */
object EditMerge {
    /** Un dato que cambiaron los dos equipos: el campo, lo que se veía, lo que puso este equipo y lo que había puesto el otro. */
    data class Clash(val field: String, val was: String? = null, val mine: String? = null, val theirs: String? = null) {
        /** "precio: RD$150.00 → RD$160.00 aquí, RD$155.00 en otra caja" (o solo el campo si no se muestra el valor). */
        val text: String
            get() = if (was == null || mine == null || theirs == null) this.field else "${this.field}: $was → $mine aquí, $theirs en otra caja"
    }

    /** Lo que sale en la actividad: "Arroz (precio: 150 → 160 aquí, 155 en otra caja; mínimo: …)". */
    const val AUDIT_TITLE = "Cambió a la vez en dos equipos"
    fun auditText(name: String, clashes: List<Clash>): String = "$name (${clashes.joinToString("; ") { it.text }})"

    /** Cómo se muestran los valores en la actividad (el dinero con su símbolo, la categoría por su nombre). */
    class Names(
        val money: (Long) -> String = { Money.format(it) },
        val category: (Long?) -> String = { it?.toString() ?: "sin categoría" },
        val supplier: (Long?) -> String = { it?.toString() ?: "sin proveedor" },
    )

    private class Pick {
        val clashes = mutableListOf<Clash>()

        /** Un dato que siempre viaja: si quien guarda no lo cambió, queda el de ahora. */
        fun <T> keep(field: String, new: T, was: T, now: T, show: ((T) -> String)? = { it.toString() }, same: (T, T) -> Boolean = { a, b -> a == b }): T {
            if (same(new, was)) return now
            if (!same(now, was) && !same(now, new)) clashes += clash(field, was, new, now, show)
            return new
        }

        /** Un dato que puede no venir (null = no se toca): si quien guarda no lo cambió, no se toca. */
        fun <T : Any> opt(field: String, new: T?, was: T?, now: T?, show: ((T) -> String)? = null, same: (T, T) -> Boolean = { a, b -> a == b }): T? {
            if (new == null) return null
            if (was == null) return new // La pantalla no lo tenía al abrir: se guarda como siempre.
            if (same(new, was)) return null
            if (now != null && !same(now, was) && !same(now, new)) clashes += clash(field, was, new, now, show)
            return new
        }

        private fun <T> clash(field: String, was: T, new: T, now: T, show: ((T) -> String)?) =
            if (show == null) Clash(field) else Clash(field, show(was), show(new), show(now))
    }

    private fun yes(b: Boolean) = if (b) "sí" else "no"
    private fun text(s: String) = s.trim().ifBlank { "(vacío)" }
    private fun sameText(a: String, b: String) = a.trim() == b.trim()
    private fun sameQty(a: Double, b: Double) = abs(a - b) < 1e-9

    /**
     * El producto como está ahora, en la forma en que lo manda su ficha (para comparar con lo que se veía al abrirla).
     * La existencia no va (guardar el producto nunca la cambia).
     */
    fun productNow(p: Product, business: Double): ProductDraft {
        val (taxable, rate) = Itbis.draftOf(Itbis.choiceOf(p.taxable == 1L, p.taxRate, business))
        return p.asDraft().copy(
            taxable = taxable, taxRate = rate,
            packs = Packs.of(p),
            scale = ScaleInfo(p.scaleCode, p.shelfDays.toInt()),
            weigh = WeighInfo(p.weighTare, p.weighMin, p.weighQuick == 1L),
            drug = DrugInfo(p.activeIngredient, p.strength, p.dosageForm, p.lab, p.rxRequired == 1L, p.controlled),
            areaId = p.areaId ?: 0L,
            offer = if (p.offerPrice > 0) OfferInfo(p.offerPrice, Offers.day(p.offerUntil)?.toString() ?: "") else OfferInfo(0, ""),
            discount = if (p.discountPct > 0) DiscountInfo(p.discountPct.toInt(), Offers.day(p.discountUntil)?.toString() ?: "") else DiscountInfo(0, ""),
            askPrice = AskPrice(p.askPrice == 1L, if (p.askPrice == 1L) p.askDetail else ""),
            meat = MeatInfo(p.buyUnit, p.carcass == 1L),
            wholesale = WholesaleInfo(p.wholesaleMode.toInt(), p.wholesalePrice, p.wholesaleMin),
            bookSpa = p.bookSpa == 1L,
        )
    }

    /**
     * Junta lo que manda un equipo ([new], con lo que se veía al abrir la ficha [was]) con el producto como está ahora
     * ([now], de [productNow]): lo que no cambió queda como está; lo que cambió, como lo puso. Devuelve el borrador que se
     * guarda y los datos que cambiaron los dos.
     */
    fun product(new: ProductDraft, was: ProductDraft, now: ProductDraft, names: Names = Names()): Pair<ProductDraft, List<Clash>> {
        val k = Pick()
        val money = names.money
        // ITBIS: exento o la tasa, juntos (taxable y su tasa son un solo dato en la ficha).
        fun tax(d: ProductDraft) = if (!d.taxable) false to 0.0 else true to (d.taxRate ?: -1.0)
        fun taxText(t: Pair<Boolean, Double>) = if (!t.first) "exento" else if (t.second > 0) percentText(t.second) else "con ITBIS"
        val taxChanged = tax(new) != tax(was)
        val taxPick = k.keep("ITBIS", tax(new), tax(was), tax(now), ::taxText)
        // Oferta o descuento, juntos (guardar uno borra el otro).
        val cutNew = new.offer to new.discount
        fun cutText(c: Pair<OfferInfo?, DiscountInfo?>) = when {
            (c.first?.price ?: 0) > 0 -> "oferta ${money(c.first!!.price)}"
            (c.second?.pct ?: 0) > 0 -> "descuento ${c.second!!.pct} %"
            else -> "sin oferta ni descuento"
        }
        val cut = if (new.offer == null && new.discount == null) null
            else k.opt("oferta o descuento", cutNew, (was.offer to was.discount).takeIf { it.first != null || it.second != null }, now.offer to now.discount, ::cutText)
        val merged = new.copy(
            name = k.keep("nombre", new.name, was.name, now.name, ::text, ::sameText),
            code = k.keep("código", new.code, was.code, now.code, ::text, ::sameText),
            categoryId = k.keep("categoría", new.categoryId, was.categoryId, now.categoryId, names.category),
            supplierId = k.keep("proveedor", new.supplierId, was.supplierId, now.supplierId, names.supplier),
            cost = k.keep("costo", new.cost, was.cost, now.cost, money),
            price = k.keep("precio", new.price, was.price, now.price, money),
            minStock = k.keep("mínimo", new.minStock, was.minStock, now.minStock, { it.fmtQty() }, ::sameQty),
            unit = k.keep("unidad", new.unit, was.unit, now.unit, ::text, ::sameText),
            taxable = taxPick.first,
            taxRate = if (taxChanged) new.taxRate else null,
            trackStock = k.keep("lleva existencia", new.trackStock, was.trackStock, now.trackStock, ::yes),
            imagePath = k.keep("foto", new.imagePath, was.imagePath, now.imagePath, null),
            description = k.keep("descripción", new.description, was.description, now.description, null, ::sameText),
            isService = k.keep("servicio", new.isService, was.isService, now.isService, ::yes),
            serialized = k.keep("IMEI o serie", new.serialized, was.serialized, now.serialized, ::yes),
            variantGroup = k.keep("variante", new.variantGroup, was.variantGroup, now.variantGroup, null, ::sameText),
            variantName = k.keep("nombre de la variante", new.variantName, was.variantName, now.variantName, ::text, ::sameText),
            sessions = k.keep("sesiones", new.sessions, was.sessions, now.sessions),
            sessionDays = k.keep("días de las sesiones", new.sessionDays, was.sessionDays, now.sessionDays),
            membership = k.keep("membresía", new.membership, was.membership, now.membership, ::yes),
            rollover = k.keep("sesiones que pasan al mes siguiente", new.rollover, was.rollover, now.rollover, ::yes),
            packs = k.opt("presentaciones", new.packs, was.packs, now.packs),
            washPrices = k.opt("precios por vehículo", new.washPrices, was.washPrices, now.washPrices),
            washPlan = k.opt("plan de lavados", new.washPlan, was.washPlan, now.washPlan),
            scale = k.opt("báscula", new.scale, was.scale, now.scale, { "${it.code.ifBlank { "sin número" }}, ${it.days} días" }) { a, b -> a.code.trim() == b.code.trim() && a.days == b.days },
            weigh = k.opt("venta por peso", new.weigh, was.weigh, now.weigh),
            drug = k.opt("farmacia", new.drug, was.drug, now.drug),
            areaId = k.opt("área", new.areaId, was.areaId, now.areaId),
            offer = cut?.first,
            discount = cut?.second,
            askPrice = k.opt("precio al vender", new.askPrice, was.askPrice, now.askPrice),
            meat = k.opt("la compro por", new.meat, was.meat, now.meat),
            wholesale = k.opt("precio por mayor", new.wholesale, was.wholesale, now.wholesale, { w ->
                when (w.mode) { Wholesale.FIXED -> "fijo ${money(w.price)}"; Wholesale.NONE -> "no se vende por mayor"; else -> "con el % general" } +
                    (if (w.min > 0) " desde ${w.min.fmtQty()}" else "")
            }),
            bookSpa = k.opt("se reserva en Masajes", new.bookSpa, was.bookSpa, now.bookSpa, ::yes),
        )
        return merged to k.clashes
    }

    /**
     * Lo mismo para un cliente: [op] con su [Op.SaveClient.was] contra el cliente como está ahora. Devuelve la operación que
     * se guarda (sin [Op.SaveClient.was]) y los datos que cambiaron los dos.
     */
    fun client(op: Op.SaveClient, now: Client): Pair<Op.SaveClient, List<Clash>> {
        val was = op.was ?: return op to emptyList()
        val n = ClientWas.of(now)
        val k = Pick()
        fun day(s: String) = Birthday.normalize(s) ?: s.trim()
        fun dayText(s: String) = Birthday.label(day(s)).ifBlank { "sin cumpleaños" }
        val merged = op.copy(
            name = k.keep("nombre", op.name, was.name, n.name, ::text, ::sameText),
            phone = k.keep("teléfono", op.phone, was.phone, n.phone, ::text, ::sameText),
            email = k.keep("correo", op.email, was.email, n.email, ::text, ::sameText),
            docId = k.keep("cédula o RNC", op.docId, was.docId, n.docId, ::text, ::sameText),
            address = k.keep("dirección", op.address, was.address, n.address, ::text, ::sameText),
            notes = k.keep("notas", op.notes, was.notes, n.notes, null, ::sameText),
            healthNotes = k.opt("notas de salud", op.healthNotes, was.healthNotes, n.healthNotes, null, ::sameText),
            birthday = k.opt("cumpleaños", op.birthday, was.birthday, n.birthday, ::dayText) { a, b -> day(a) == day(b) },
            wholesale = k.opt("cliente por mayor", op.wholesale, was.wholesale, n.wholesale, ::yes),
            was = null,
        )
        return merged to k.clashes
    }

    /** Lo que se manda a un principal que no sabe juntar (nivel de red anterior a [com.vitrinapos.net.NET_LEVEL_FIELD_MERGE]): sin lo que se veía. */
    fun withoutWas(op: Op): Op = when (op) {
        is Op.SaveProduct -> if (op.was != null) op.copy(was = null) else op
        is Op.SaveClient -> if (op.was != null) op.copy(was = null) else op
        else -> op
    }
}
