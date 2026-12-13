ALTER TABLE promocion
    ADD COLUMN codigo_descuento VARCHAR(40) NULL AFTER nombre;

UPDATE promocion SET codigo_descuento = 'VITAMINAS10' WHERE id = 1 AND codigo_descuento IS NULL;
UPDATE promocion SET codigo_descuento = 'PARA2X1' WHERE id = 2 AND codigo_descuento IS NULL;
UPDATE promocion SET codigo_descuento = 'FEFO25' WHERE id = 3 AND codigo_descuento IS NULL;
UPDATE promocion SET codigo_descuento = CONCAT('PROMO', id) WHERE codigo_descuento IS NULL;

ALTER TABLE promocion
    MODIFY COLUMN codigo_descuento VARCHAR(40) NOT NULL,
    ADD UNIQUE KEY uk_promocion_codigo_descuento (codigo_descuento);
