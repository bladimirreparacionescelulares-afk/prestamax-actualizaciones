-- 1.68: registro desde la página web. El WhatsApp del dueño y de dónde vino la cuenta (web o app).
ALTER TABLE negocio ADD COLUMN IF NOT EXISTS whatsapp TEXT NOT NULL DEFAULT '';
ALTER TABLE negocio ADD COLUMN IF NOT EXISTS origen TEXT NOT NULL DEFAULT '';
