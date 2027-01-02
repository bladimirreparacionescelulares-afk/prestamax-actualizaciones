package com.vitrinapos.data

/**
 * La guía "¿Vienes de otro programa?": cómo sacar los productos del programa de antes. Por ahora solo los pasos
 * generales ("Otro"); para agregar uno se pone aquí con sus pasos y, si hay, la foto de cada paso (el nombre de la
 * imagen en los recursos de la app). En los pasos, lo que va entre ** sale en negrita.
 */
object OtherPrograms {
    class Step(val text: String, val image: String? = null)
    class Program(val name: String, val steps: List<Step>)

    val list: List<Program> = listOf(
        Program(
            "Otro", listOf(
                Step("Abre **Inventario** o **Reportes** en tu programa y busca la lista de productos"),
                Step("Toca **Exportar** → **Excel** (o **Guardar como Excel**) y guárdalo en la computadora, en una memoria USB o en tu correo"),
                Step("En Vitrina: **Desde un archivo** y elige ese Excel"),
            ),
        ),
    )

    /** Si el programa no exporta. */
    const val FALLBACK = "¿No tiene **Exportar**? Imprime el inventario a **PDF** o copia la lista y usa **Pegar desde Excel**. Si nada sirve, escríbenos y te ayudamos a pasarlos."
}
