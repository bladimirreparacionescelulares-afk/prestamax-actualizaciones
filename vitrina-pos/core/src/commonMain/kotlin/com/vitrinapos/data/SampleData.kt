package com.vitrinapos.data

import com.vitrinapos.ui.theme.CategoryPalette

/** Productos de ejemplo para probar la app, los de su tipo de negocio ([BusinessCopy.samples]). Se pueden borrar desde el catálogo. */
object SampleData {
    suspend fun load(repo: Repository) {
        check(!repo.settings.value.fiscalEnabled) { "Con facturación electrónica activa no se cargan datos de ejemplo." }
        // Solo en un negocio vacío: antes se podían cargar dos veces y quedaban categorías y productos repetidos.
        check(repo.db.productQueries.selectActive().executeAsList().isEmpty() && repo.db.categoryQueries.selectAll().executeAsList().isEmpty()) {
            "Este negocio ya tiene productos: los datos de ejemplo solo se cargan en un negocio vacío."
        }
        // Los ejemplos de su tipo de negocio (un spa recibe servicios y paquetes de masajes, no fundas de celular).
        val ex = BusinessCopy.samples(repo.settings.value)
        val cats = ex.categories.mapIndexed { i, n -> n to repo.saveCategory(null, n, CategoryPalette[i % CategoryPalette.size]) }.toMap()
        val sups = ex.suppliers.map { (name, contact, phone) -> repo.saveSupplier(null, name, contact, phone, "", "", "", "") }
        ex.products.forEach { p ->
            repo.saveProduct(
                ProductDraft(
                    id = null, name = p.name, code = p.code, categoryId = cats[p.cat], supplierId = if (p.service) null else sups.getOrNull(p.supplier),
                    cost = p.cost, price = p.price, initialStock = p.stock, minStock = p.min, unit = "und",
                    taxable = true, trackStock = !p.service, imagePath = null, description = "", isService = p.service, sessions = p.sessions,
                ),
            )
        }
        ex.clients.forEach { c -> repo.saveClient(null, c.name, c.phone, "", c.taxId, c.address, "") }
    }
}
