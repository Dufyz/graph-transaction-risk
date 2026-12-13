-- Tabelas do integrador (ver docs/mapeamento-ids.md). Idempotente: pode rodar várias vezes.
CREATE SCHEMA IF NOT EXISTS integracao;

CREATE TABLE IF NOT EXISTS integracao.id_mapping (
  canonical_id UUID        PRIMARY KEY,
  entity_type  VARCHAR(30) NOT NULL,
  pg_id        BIGINT      NOT NULL,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
  last_occurred_at TIMESTAMPTZ,
  UNIQUE (entity_type, pg_id)
);

ALTER TABLE integracao.id_mapping ADD COLUMN IF NOT EXISTS last_occurred_at TIMESTAMPTZ;

CREATE TABLE IF NOT EXISTS integracao.processed_event (
  event_id     UUID        PRIMARY KEY,
  processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Dead-letter do integrador (docs/tratamento-falhas.md): eventos que esgotaram o retry ou são
-- inválidos. O reprocessamento atualiza a mesma linha (status, erro, reprocessos, atualizado_em).
CREATE TABLE IF NOT EXISTS integracao.dead_letter (
  id            BIGSERIAL    PRIMARY KEY,
  canal         VARCHAR(100) NOT NULL,
  event_id      UUID,
  event_type    VARCHAR(100),
  entity_type   VARCHAR(100),
  status        VARCHAR(20)  NOT NULL
                CHECK (status IN ('PENDENTE', 'INVALIDO', 'REPROCESSADO', 'ABANDONADO')),
  erro          TEXT         NOT NULL,
  tentativas    INT          NOT NULL,
  reprocessos   INT          NOT NULL DEFAULT 0,
  criado_em     TIMESTAMPTZ  NOT NULL DEFAULT now(),
  atualizado_em TIMESTAMPTZ  NOT NULL DEFAULT now(),
  evento        TEXT         NOT NULL
);

CREATE INDEX IF NOT EXISTS dead_letter_pendente
  ON integracao.dead_letter (criado_em, id) WHERE status = 'PENDENTE';
