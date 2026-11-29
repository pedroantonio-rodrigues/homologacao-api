-- CNPJ unico entre parceiros.
-- A comparacao ignora a mascara e a diferenca entre maiusculas e minusculas, porque ha dados antigos
-- gravados com pontuacao. Os valores armazenados nao sao alterados.
-- Se ja houver CNPJs repetidos, a criacao do indice falha, a transacao e desfeita e nenhuma linha e
-- apagada: os cadastros precisam ser corrigidos antes de uma nova tentativa (ver README).
create unique index uk_partners_cnpj
    on partners ((nullif(upper(regexp_replace(cnpj, '[^0-9A-Za-z]', '', 'g')), '')));
