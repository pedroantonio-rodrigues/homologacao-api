-- Torna a coluna required obrigatoria em document_types.
-- Valores nulos existentes sao convertidos para true (obrigatorio) antes da alteracao da coluna,
-- garantindo que tipos antigos nao quebrem a verificacao de homologacao.
update document_types
set required = true
where required is null;

alter table document_types
    alter column required set not null;
