package com.vitrinapos.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vitrinapos.LocalAppState

/** El logo del negocio (Configuración → Negocio), listo para dibujar; null si no tiene o no se pudo leer. */
@Composable
fun rememberBusinessLogo(): ImageBitmap? {
    val app = LocalAppState.current
    val s = app.settings
    return rememberImage(app.repo.imageFile(s.logoPath), 160)
}

/**
 * El logo en un cuadro blanco con sombra suave (maqueta maq-cuenta, A1): se ve bien sobre el color de cualquier panel y no se
 * recorta (cabe entero). [outlined]: con un borde fino, para el panel claro.
 */
@Composable
fun BusinessLogoTile(logo: ImageBitmap, size: Dp = 48.dp, outlined: Boolean = false) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.size(size).shadow(if (outlined) 2.dp else 5.dp, shape).clip(shape).background(Color.White)
            .then(if (outlined) Modifier.border(1.dp, Color(0xFFE3E9E6), shape) else Modifier).padding(4.dp).testTag("logo-negocio"),
        contentAlignment = Alignment.Center,
    ) { Image(logo, contentDescription = "Logo del negocio", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
}
