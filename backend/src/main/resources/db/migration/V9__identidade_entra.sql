-- Vínculo técnico temporário para as referências locais; não vincular por e-mail.
ALTER TABLE usuarios ADD COLUMN tenant_id VARCHAR(36) NULL;
ALTER TABLE usuarios ADD COLUMN object_id VARCHAR(36) NULL;
ALTER TABLE usuarios ADD CONSTRAINT uk_usuarios_entra UNIQUE (tenant_id, object_id);
