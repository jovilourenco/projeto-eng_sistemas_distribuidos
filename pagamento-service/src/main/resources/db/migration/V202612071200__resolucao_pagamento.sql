-- Uma tentativa anulada não chegou a cobrar: não possui valor, método nem simulação.
-- A chave única existente continua arbitrando a corrida com INSERT da cobrança da PR #58.
ALTER TABLE pagamento.pagamento
    ALTER COLUMN valor DROP NOT NULL,
    ALTER COLUMN metodo_pagamento DROP NOT NULL,
    ALTER COLUMN simulacao DROP NOT NULL;

ALTER TABLE pagamento.pagamento
    ADD CONSTRAINT ck_pagamento_resultado_campos CHECK (
        (status = 'ANULADA' AND valor IS NULL AND metodo_pagamento IS NULL AND simulacao IS NULL)
        OR (status IN ('APROVADO', 'RECUSADO') AND valor IS NOT NULL
            AND metodo_pagamento IS NOT NULL AND simulacao IS NOT NULL)
    );
