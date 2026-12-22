-- FocusGram V7: Разрешаем роль ADMIN в users.role и тип ADMIN_GRANT в gift_transfers.transfer_type.
-- Без этой миграции назначение ADMIN и выдача подарков администратором падали с ошибкой CHECK constraint.

ALTER TABLE users
    DROP CONSTRAINT IF EXISTS users_role_check;

ALTER TABLE users
    ADD CONSTRAINT users_role_check CHECK (role IN ('USER', 'ADMIN', 'OWNER'));

ALTER TABLE gift_transfers
    DROP CONSTRAINT IF EXISTS gift_transfers_transfer_type_check;

ALTER TABLE gift_transfers
    ADD CONSTRAINT gift_transfers_transfer_type_check CHECK (
        transfer_type IN ('MINT', 'GIFT', 'TRANSFER', 'MARKET_BUY', 'OWNER_GRANT', 'ADMIN_GRANT')
    );
