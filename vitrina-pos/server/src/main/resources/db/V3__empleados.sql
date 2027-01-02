-- 2.3: empleados con su propio correo. Cada fila une un correo (cuenta) con un usuario (PIN) de un negocio.
CREATE TABLE miembro (
  id BIGSERIAL PRIMARY KEY,
  cuenta_id BIGINT REFERENCES cuenta(id),      -- vacío mientras la invitación no se acepta
  negocio_id BIGINT NOT NULL REFERENCES negocio(id),
  usuario_id BIGINT NOT NULL,                  -- el usuario (con su PIN) dentro del negocio
  correo TEXT NOT NULL,
  codigo_hash TEXT,
  vence TIMESTAMPTZ,
  intentos INT NOT NULL DEFAULT 0,
  estado TEXT NOT NULL DEFAULT 'INVITADO',     -- INVITADO, ACTIVO, QUITADO
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  aceptado TIMESTAMPTZ
);
CREATE UNIQUE INDEX miembro_usuario ON miembro(negocio_id, usuario_id) WHERE estado <> 'QUITADO';
CREATE INDEX miembro_cuenta ON miembro(cuenta_id);
CREATE INDEX miembro_correo ON miembro(correo);
-- Celular propio de un empleado: en ese equipo solo entra ese usuario.
ALTER TABLE equipo ADD COLUMN miembro_usuario BIGINT;
