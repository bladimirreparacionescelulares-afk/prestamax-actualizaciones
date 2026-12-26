# Guía de uso de Vitrina POS

Lo que hay en esta carpeta se ve en **/guia** (en el dominio de la página y en el de la API) y en **/guia/imprimir**
(la versión para guardar en PDF). Lo arma `server/.../Guia.kt`; no hace falta tocar código para escribir.

- `indice.txt`: las 10 partes (número, color, título y de qué trata) y, debajo de cada una, los archivos de sus secciones.
- `N.M-nombre.md`: una sección (por ejemplo, `2.3-pago-combinado.md`). Su ancla es el número: `/guia#2.3`.
- `capturas/`: las capturas de la app (`.webp`, `.png` o `.jpg`). Se regeneran solas (ver abajo).
- `guia.css` y `guia.js`: el diseño, el buscador y el botón de PDF.

## Agregar una sección

1. Crea el archivo, por ejemplo `4.1-crear-un-producto.md`, con este formato:

```
# 4.1 Crear un producto

Un párrafo que explica para qué sirve. **Negrita** para los botones y `F9` para las teclas.

> Antes: lo que hace falta antes de empezar (sale en la caja verde).

1. Título corto del paso
   Explicación del paso, en una o más líneas con sangría (dos espacios o más).
2. Otro paso

![Lo que se ve en la captura](producto-nuevo-pc)

3. Se puede seguir numerando después de la captura

## Un subtítulo

- Una lista
- con puntos

> Consejo: un truco útil (sale en amarillo).

> Cuidado: algo que puede salir mal (sale en rojo).

> Un recuadro gris, sin palabra al principio, es una nota.

Un enlace a otra sección: [ver 2.1](#2.1).
<!-- Un comentario así no sale en la guía: sirve para dejar pendientes. -->
```

2. Agrégalo en `indice.txt`, debajo de su parte, con un guion: `- 4.1-crear-un-producto.md`.
   Una parte que no tiene secciones sale en el índice como "Próximamente".
3. Corre `./gradlew :server:test --tests '*GuiaTest*'`: revisa que todas las secciones carguen, que no se repitan
   números y que la página salga bien.

Escribe en español sencillo, de "tú", como le hablarías a un cajero: frases cortas, el nombre exacto de cada botón
en negrita y solo lo que la app hace de verdad. Pocas capturas por sección (una o dos).

## Capturas

Cada `![texto](nombre)` busca `capturas/nombre.webp` (o `.png` / `.jpg`). Si todavía no existe, la guía muestra un
recuadro discreto ("Captura pendiente") y no se rompe. Los nombres que terminan en `-celular` salen angostos, como
un teléfono; los demás, a lo ancho.

Las capturas son de la app de verdad, con un negocio de ejemplo. Se generan con la prueba `GuiaShots`
(`composeApp/src/desktopTest/kotlin/com/vitrinapos/GuiaShots.kt`), que las deja en esta carpeta ya reducidas:

```
cd vitrina-pos
./gradlew :composeApp:desktopTest --tests '*GuiaShots*' -Dguia=$PWD/server/src/main/resources/guia/capturas
```

Para una captura nueva, agrégala en `GuiaShots.kt` (con el mismo nombre que usas en la sección) y vuelve a correr
el comando.
