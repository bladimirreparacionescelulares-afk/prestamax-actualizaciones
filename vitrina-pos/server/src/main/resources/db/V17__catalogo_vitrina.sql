-- Catálogo Vitrina: códigos de barras compartidos entre negocios (Escanear y crear).
-- Lo que cada negocio aportó al crear un producto nuevo con código de barras: solo código, nombre, categoría, unidad,
-- ITBIS y foto. Nunca precios ni existencias. El negocio queda aquí para contar acuerdos (uno por negocio), pero no se
-- devuelve a nadie.
CREATE TABLE IF NOT EXISTS catalogo_aporte (
  codigo TEXT NOT NULL,
  negocio_id BIGINT NOT NULL REFERENCES negocio(id) ON DELETE CASCADE,
  nombre TEXT NOT NULL,
  clave TEXT NOT NULL,                      -- el nombre para comparar (minúsculas, sin acentos ni signos)
  categoria TEXT NOT NULL DEFAULT '',
  unidad TEXT NOT NULL DEFAULT '',
  itbis NUMERIC(5,2),                       -- 18, 16 o 0; NULL = no se sabe
  foto TEXT NOT NULL DEFAULT '',            -- archivo en la carpeta del catálogo
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  actualizado TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (codigo, negocio_id)
);

-- Lo que se muestra de cada código: el nombre que más negocios confirmaron. Visible con 2 negocios de acuerdo, o con
-- uno solo si nadie le puso otro nombre.
CREATE TABLE IF NOT EXISTS catalogo_producto (
  codigo TEXT PRIMARY KEY,
  nombre TEXT NOT NULL,
  busqueda TEXT NOT NULL DEFAULT '',        -- clave del nombre, para buscar por nombre
  categoria TEXT NOT NULL DEFAULT '',
  unidad TEXT NOT NULL DEFAULT 'und',
  itbis NUMERIC(5,2),
  foto TEXT NOT NULL DEFAULT '',
  confirmado INT NOT NULL DEFAULT 0,        -- negocios que le pusieron ese nombre
  negocios INT NOT NULL DEFAULT 0,          -- negocios que aportaron el código
  visible BOOLEAN NOT NULL DEFAULT false,
  actualizado TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS catalogo_producto_busqueda ON catalogo_producto (busqueda text_pattern_ops) WHERE visible;

-- Lo que se trajo de otra fuente (Open Food Facts), guardado un tiempo: lo que se encontró y lo que no.
CREATE TABLE IF NOT EXISTS catalogo_externo (
  codigo TEXT PRIMARY KEY,
  fuente TEXT NOT NULL DEFAULT 'off',
  encontrado BOOLEAN NOT NULL,
  nombre TEXT NOT NULL DEFAULT '',
  busqueda TEXT NOT NULL DEFAULT '',
  marca TEXT NOT NULL DEFAULT '',
  presentacion TEXT NOT NULL DEFAULT '',
  categoria TEXT NOT NULL DEFAULT '',
  foto TEXT NOT NULL DEFAULT '',
  vence TIMESTAMPTZ NOT NULL,
  actualizado TIMESTAMPTZ NOT NULL DEFAULT now()
);
