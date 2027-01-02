-- Vitrina Pedidos, fase 3: el directorio de negocios y los pedidos que se pagan con tarjeta en la app.

-- El directorio: solo los negocios que encendieron "Aparecer en el directorio" (y reciben pedidos por la app). Es un índice
-- de lo que el negocio ya publica en su página (nombre, categoría, sector, zonas, horario, envío): nada de sus clientes.
-- Se pone al día cuando el negocio guarda "Vender en la app" y, de vez en cuando, con sus productos.
CREATE TABLE IF NOT EXISTS tienda_directorio (
  negocio_id BIGINT PRIMARY KEY REFERENCES negocio(id) ON DELETE CASCADE,
  slug TEXT NOT NULL,
  nombre TEXT NOT NULL,
  nombre_norm TEXT NOT NULL,
  categorias TEXT NOT NULL DEFAULT '',          -- "COLMADO,BAKERY"
  tipo TEXT NOT NULL DEFAULT '',                -- "Colmado", "Supermercado"…
  sector TEXT NOT NULL DEFAULT '',
  descripcion TEXT NOT NULL DEFAULT '',
  zonas TEXT NOT NULL DEFAULT '',               -- las zonas de entrega como las guarda el negocio ("Los Mina:10000;Alma Rosa:20000")
  config TEXT NOT NULL DEFAULT '',              -- su "Vender en la app" (horario, tiempos, mínimo…)
  envio BIGINT NOT NULL DEFAULT 0,
  moneda TEXT NOT NULL DEFAULT 'RD$',
  puntos BOOLEAN NOT NULL DEFAULT FALSE,
  logo BOOLEAN NOT NULL DEFAULT FALSE,
  lat DOUBLE PRECISION,
  lng DOUBLE PRECISION,
  actualizado TIMESTAMPTZ NOT NULL DEFAULT now(),
  productos_al TIMESTAMPTZ
);

-- Los nombres de los productos que se ven en la página de cada negocio del directorio (para "Busca un producto…").
CREATE TABLE IF NOT EXISTS tienda_directorio_producto (
  negocio_id BIGINT NOT NULL REFERENCES negocio(id) ON DELETE CASCADE,
  producto_id BIGINT NOT NULL,
  nombre TEXT NOT NULL,
  nombre_norm TEXT NOT NULL,
  precio BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (negocio_id, producto_id)
);

-- "Tarjeta ahora": el pedido espera aquí mientras el cliente paga en la pasarela del negocio. Al aprobarse el pago entra al
-- negocio (Nuevo y pagado); si no paga en 30 minutos vence y nunca llega al tablero. pedido: el pedido (como lo mandó la
-- página) para hacerlo al aprobarse; se borra a los 2 días.
CREATE TABLE IF NOT EXISTS tienda_pago (
  codigo TEXT PRIMARY KEY,
  negocio_id BIGINT NOT NULL REFERENCES negocio(id) ON DELETE CASCADE,
  cliente_id BIGINT,
  pedido TEXT NOT NULL,
  monto BIGINT NOT NULL DEFAULT 0,
  intentos INT NOT NULL DEFAULT 0,
  estado TEXT NOT NULL DEFAULT 'pendiente',      -- pendiente, pagado, fallido, vencido
  mensaje TEXT NOT NULL DEFAULT '',
  numero BIGINT NOT NULL DEFAULT 0,
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  vence TIMESTAMPTZ NOT NULL
);
CREATE INDEX IF NOT EXISTS tienda_pago_vence ON tienda_pago(estado, vence);
