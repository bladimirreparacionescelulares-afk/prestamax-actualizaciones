-- Vitrina Pedidos: "Avísame en este celular" (Web Push). Cada fila es un celular (la dirección de su servicio de avisos:
-- Google, Mozilla, Microsoft o Apple, y sus dos llaves públicas p256dh y auth) que pidió los avisos de:
--  - un pedido (negocio_id + codigo: la clave del seguimiento; sirve también sin cuenta), o
--  - la cuenta del cliente (cliente_id): todos sus pedidos. Va con la sesión de ese celular (sesion_id): al salir de la
--    cuenta, cerrarla desde otro equipo o borrar la cuenta, la fila se borra sola.
-- No guarda nada del pedido ni del cliente fuera de eso: el aviso va cifrado de punta a punta (solo ese celular lo lee).
-- equipo: "Chrome en Android" (para reconocerlo). ultimo_ok: la última vez que el servicio aceptó un aviso. fallos: los
-- errores seguidos (con 5 se borra; si el servicio dice que ya no existe, se borra al momento). Las de un pedido se borran
-- cuando el pedido termina o a los 3 días.
CREATE TABLE IF NOT EXISTS push_suscripcion (
  id BIGSERIAL PRIMARY KEY,
  endpoint TEXT NOT NULL,
  p256dh TEXT NOT NULL,
  auth TEXT NOT NULL,
  cliente_id BIGINT REFERENCES cliente(id) ON DELETE CASCADE,
  sesion_id BIGINT REFERENCES cliente_sesion(id) ON DELETE CASCADE,
  negocio_id BIGINT REFERENCES negocio(id) ON DELETE CASCADE,
  codigo TEXT,
  equipo TEXT NOT NULL DEFAULT '',
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  ultimo_ok TIMESTAMPTZ,
  fallos INT NOT NULL DEFAULT 0,
  CHECK ((cliente_id IS NOT NULL AND codigo IS NULL) OR (cliente_id IS NULL AND negocio_id IS NOT NULL AND codigo IS NOT NULL))
);
CREATE UNIQUE INDEX IF NOT EXISTS push_suscripcion_cuenta ON push_suscripcion (endpoint, cliente_id) WHERE cliente_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS push_suscripcion_pedido ON push_suscripcion (endpoint, negocio_id, codigo) WHERE codigo IS NOT NULL;
CREATE INDEX IF NOT EXISTS push_suscripcion_cliente ON push_suscripcion (cliente_id) WHERE cliente_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS push_suscripcion_codigo ON push_suscripcion (negocio_id, codigo) WHERE codigo IS NOT NULL;
CREATE INDEX IF NOT EXISTS push_suscripcion_endpoint ON push_suscripcion (endpoint);
