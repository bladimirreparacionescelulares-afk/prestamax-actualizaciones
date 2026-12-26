-- Vitrina Pedidos, fase 2: las cuentas de los clientes (los que piden), en la base de control porque un cliente pide a
-- muchos negocios. No son las cuentas de los dueños (tabla cuenta): son otra cosa y no entran a Vitrina POS.
-- La contraseña va con la misma protección que la de los dueños (PBKDF2-SHA256 con sal). El teléfono se guarda como lo
-- escribió y sus últimos 10 dígitos (telefono_clave) para compararlo.
CREATE TABLE IF NOT EXISTS cliente (
  id BIGSERIAL PRIMARY KEY,
  nombre TEXT NOT NULL,
  telefono TEXT NOT NULL DEFAULT '',
  telefono_clave TEXT NOT NULL DEFAULT '',
  correo TEXT NOT NULL UNIQUE,
  hash_contrasena TEXT NOT NULL,
  verificado BOOLEAN NOT NULL DEFAULT FALSE,
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  actualizado TIMESTAMPTZ NOT NULL DEFAULT now(),
  ultimo_acceso TIMESTAMPTZ
);

-- Los códigos de 6 números por correo: confirmar el correo ('verificar') y cambiar la contraseña ('restablecer').
-- Solo se guarda su huella (nunca el código); vale el último de cada tipo, 5 intentos y vence.
CREATE TABLE IF NOT EXISTS cliente_codigo (
  id BIGSERIAL PRIMARY KEY,
  cliente_id BIGINT NOT NULL REFERENCES cliente(id) ON DELETE CASCADE,
  tipo TEXT NOT NULL,
  codigo_hash TEXT NOT NULL,
  vence TIMESTAMPTZ NOT NULL,
  intentos INT NOT NULL DEFAULT 0,
  usado BOOLEAN NOT NULL DEFAULT FALSE,
  creado TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS cliente_codigo_cliente ON cliente_codigo(cliente_id, tipo);

-- Las sesiones abiertas (una por celular). Solo se guarda la huella de la ficha; salir, cambiar la contraseña o borrar la
-- cuenta las cierra.
CREATE TABLE IF NOT EXISTS cliente_sesion (
  id BIGSERIAL PRIMARY KEY,
  cliente_id BIGINT NOT NULL REFERENCES cliente(id) ON DELETE CASCADE,
  ficha_hash TEXT NOT NULL UNIQUE,
  equipo TEXT NOT NULL DEFAULT '',
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  vence TIMESTAMPTZ NOT NULL,
  ultimo_uso TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS cliente_sesion_cliente ON cliente_sesion(cliente_id);

-- Las direcciones guardadas: Casa, Trabajo u otra, con la referencia, el sector y (si la dio) la ubicación.
CREATE TABLE IF NOT EXISTS cliente_direccion (
  id BIGSERIAL PRIMARY KEY,
  cliente_id BIGINT NOT NULL REFERENCES cliente(id) ON DELETE CASCADE,
  etiqueta TEXT NOT NULL DEFAULT 'Casa',
  direccion TEXT NOT NULL,
  referencia TEXT NOT NULL DEFAULT '',
  sector TEXT NOT NULL DEFAULT '',
  lat DOUBLE PRECISION,
  lng DOUBLE PRECISION,
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  actualizado TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS cliente_direccion_cliente ON cliente_direccion(cliente_id);

-- Los negocios favoritos (el corazón en la página del negocio).
CREATE TABLE IF NOT EXISTS cliente_favorito (
  cliente_id BIGINT NOT NULL REFERENCES cliente(id) ON DELETE CASCADE,
  negocio_id BIGINT NOT NULL REFERENCES negocio(id) ON DELETE CASCADE,
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (cliente_id, negocio_id)
);

-- "Mis pedidos": qué pedido hizo con su cuenta en qué negocio (el pedido en sí vive en la base del negocio).
CREATE TABLE IF NOT EXISTS cliente_pedido (
  id BIGSERIAL PRIMARY KEY,
  cliente_id BIGINT NOT NULL REFERENCES cliente(id) ON DELETE CASCADE,
  negocio_id BIGINT NOT NULL REFERENCES negocio(id) ON DELETE CASCADE,
  codigo TEXT NOT NULL,
  numero BIGINT NOT NULL DEFAULT 0,
  total BIGINT NOT NULL DEFAULT 0,
  articulos INT NOT NULL DEFAULT 0,
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (negocio_id, codigo)
);
CREATE INDEX IF NOT EXISTS cliente_pedido_cliente ON cliente_pedido(cliente_id, creado DESC);
