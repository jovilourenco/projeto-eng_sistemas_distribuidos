ALTER TABLE reserva.reserva
    ADD COLUMN intervencao_manual boolean NOT NULL DEFAULT false,
    ADD COLUMN data_ultimo_reenvio timestamp NULL,
    ADD COLUMN numero_tentativa int4 NOT NULL DEFAULT 0,
    ADD COLUMN data_tentativa timestamp NULL;

-- Sem o número original da tentativa, não há chave segura para consultar ou anular no Serviço de Pagamentos.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM reserva.reserva WHERE estado = 'PROCESSANDO_PAGAMENTO') THEN
        RAISE EXCEPTION 'Existem pagamentos em processamento sem dados da tentativa; resolva-os antes desta migration';
    END IF;
END $$;

COMMENT ON COLUMN reserva.reserva.intervencao_manual IS
    'Indica violação de invariante da SAGA que requer intervenção manual';

COMMENT ON COLUMN reserva.reserva.data_ultimo_reenvio IS
    'Momento do último reenvio de comando da SAGA; atualiza a versão para impedir reenvio após mudança de estado';

COMMENT ON COLUMN reserva.reserva.numero_tentativa IS
    'Número da última tentativa de cobrança, usado na chave idempotente do Serviço de Pagamentos';

COMMENT ON COLUMN reserva.reserva.data_tentativa IS
    'Início da tentativa atual para resolução posterior de resultado desconhecido';

CREATE TABLE reserva.chave_pagamento (
    id uuid NOT NULL,
    id_reserva uuid NOT NULL REFERENCES reserva.reserva (id_reserva),
    chave varchar(255) NOT NULL,
    hash_requisicao varchar(64) NOT NULL,
    CONSTRAINT chave_pagamento_pk PRIMARY KEY (id),
    CONSTRAINT chave_pagamento_reserva_chave_uk UNIQUE (id_reserva, chave)
);

INSERT INTO reserva.chave_pagamento (id, id_reserva, chave, hash_requisicao)
SELECT gen_random_uuid(), id_reserva, chave_pagamento, hash_pagamento
FROM reserva.reserva
WHERE chave_pagamento IS NOT NULL;

COMMENT ON TABLE reserva.chave_pagamento IS
    'Chaves de pedidos de pagamento; a chave é removida quando a tentativa termina sem cobrança e a reserva volta a AGUARDANDO_PAGAMENTO (ADR-002)';
