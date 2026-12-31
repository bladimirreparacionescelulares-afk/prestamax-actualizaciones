-- Seguridad, fase 1 (V33): verificación en dos pasos, códigos de respaldo, navegadores conocidos, dónde entraste y
-- registro del panel.

-- La verificación en dos pasos de una cuenta: con la app de códigos (la clave va cifrada con la MASTER_KEY) o por correo.
CREATE TABLE IF NOT EXISTS cuenta_dos_pasos (
    cuenta_id       BIGINT PRIMARY KEY REFERENCES cuenta(id) ON DELETE CASCADE,
    metodo          TEXT NOT NULL DEFAULT 'app',
    secreto         TEXT NOT NULL DEFAULT '',
    activo          BOOLEAN NOT NULL DEFAULT FALSE,
    ultimo_paso     BIGINT NOT NULL DEFAULT -1,
    activado        TIMESTAMPTZ,
    intentos        INT NOT NULL DEFAULT 0,
    bloqueado_hasta TIMESTAMPTZ
);

-- Códigos de respaldo: solo su huella; cada uno sirve una vez.
CREATE TABLE IF NOT EXISTS cuenta_respaldo (
    id        BIGSERIAL PRIMARY KEY,
    cuenta_id BIGINT NOT NULL REFERENCES cuenta(id) ON DELETE CASCADE,
    huella    TEXT NOT NULL,
    usado     TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS cuenta_respaldo_cuenta ON cuenta_respaldo(cuenta_id);

-- Códigos de 6 números por correo para entrar (vencen a los 10 minutos, 5 intentos).
CREATE TABLE IF NOT EXISTS cuenta_codigo_correo (
    id        BIGSERIAL PRIMARY KEY,
    cuenta_id BIGINT NOT NULL REFERENCES cuenta(id) ON DELETE CASCADE,
    huella    TEXT NOT NULL,
    vence     TIMESTAMPTZ NOT NULL,
    intentos  INT NOT NULL DEFAULT 0,
    usado     BOOLEAN NOT NULL DEFAULT FALSE,
    creado    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS cuenta_codigo_correo_cuenta ON cuenta_codigo_correo(cuenta_id, id DESC);

-- Navegadores que ya entraron (huella de una cookie propia): para avisar de uno nuevo y "no pedir el código por 30 días".
CREATE TABLE IF NOT EXISTS cuenta_navegador (
    id              BIGSERIAL PRIMARY KEY,
    cuenta_id       BIGINT NOT NULL REFERENCES cuenta(id) ON DELETE CASCADE,
    huella          TEXT NOT NULL,
    confiable_hasta TIMESTAMPTZ,
    visto           TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (cuenta_id, huella)
);

-- Dónde has entrado: cada entrada a Mi cuenta (con su sesión, que se puede cerrar sola), cada equipo nuevo con la app
-- y los intentos fallidos. No se guarda la dirección IP, solo la ciudad aproximada si el proxy la manda.
CREATE TABLE IF NOT EXISTS cuenta_acceso (
    id                BIGSERIAL PRIMARY KEY,
    cuenta_id         BIGINT NOT NULL REFERENCES cuenta(id) ON DELETE CASCADE,
    cuando            TIMESTAMPTZ NOT NULL DEFAULT now(),
    tipo              TEXT NOT NULL,
    navegador         TEXT NOT NULL DEFAULT '',
    lugar             TEXT NOT NULL DEFAULT '',
    sesion            TEXT NOT NULL DEFAULT '',
    cerrada           BOOLEAN NOT NULL DEFAULT FALSE,
    ultimo            TIMESTAMPTZ NOT NULL DEFAULT now(),
    confirmado_hasta  TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS cuenta_acceso_cuenta ON cuenta_acceso(cuenta_id, cuando DESC);
CREATE INDEX IF NOT EXISTS cuenta_acceso_sesion ON cuenta_acceso(sesion) WHERE sesion <> '';

-- Lo que se hizo en el panel de administración.
CREATE TABLE IF NOT EXISTS panel_registro (
    id      BIGSERIAL PRIMARY KEY,
    cuando  TIMESTAMPTZ NOT NULL DEFAULT now(),
    accion  TEXT NOT NULL,
    detalle TEXT NOT NULL DEFAULT '',
    lugar   TEXT NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS panel_registro_cuando ON panel_registro(cuando DESC);
