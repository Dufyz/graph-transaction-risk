package br.ufg.inf.graphtransactionrisk.integrador.massa;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Conjunto de dados de demonstração, independente de banco. Cada registro tem uma {@code chave}
 * estável (ex.: {@code conta:007}); o ID canônico (UUID) é derivado da chave, então rodar a carga
 * de novo gera sempre os mesmos IDs.
 *
 * @param regras       catálogo de regras, gravado pela carga do PostgreSQL
 * @param clientes     clientes, com endereço
 * @param contas       contas, cada uma de um cliente
 * @param dispositivos dispositivos
 * @param usos         vínculos conta–dispositivo
 * @param transacoes   transações já avaliadas
 * @param aneis        grupos de contas de cada cenário de fraude (chave do cenário → chaves das contas)
 */
public record DadosMassa(
        List<Regra> regras,
        List<Cliente> clientes,
        List<Conta> contas,
        List<Dispositivo> dispositivos,
        List<Uso> usos,
        List<Transacao> transacoes,
        Map<String, List<String>> aneis) {

    /**
     * Regra do catálogo (docs/regras-risco.md).
     *
     * @param codigo    código da regra (ex.: {@code VALOR_ALTO})
     * @param descricao quando a regra dispara
     * @param peso      quanto soma ao score
     */
    public record Regra(String codigo, String descricao, int peso) {
    }

    /**
     * Cliente de demonstração, com o endereço em campos separados.
     *
     * @param chave     chave estável (ex.: {@code cliente:007}), origem do UUID
     * @param nome      nome completo
     * @param documento documento, com o prefixo da massa (ex.: {@code demo-0007})
     * @param criadoEm  criação do cadastro
     * @param rua       logradouro
     * @param numero    número do endereço
     * @param cidade    cidade
     * @param uf        UF
     * @param cep       CEP
     */
    public record Cliente(String chave, String nome, String documento, Instant criadoEm,
                          String rua, String numero, String cidade, String uf, String cep) {
        /**
         * ID canônico, derivado da chave.
         *
         * @return {@link #idCanonico(String)} da chave
         */
        public UUID id() {
            return idCanonico(chave);
        }
    }

    /**
     * Conta de demonstração.
     *
     * @param chave        chave estável, origem do UUID
     * @param clienteChave chave do titular
     * @param numero       número da conta, com o prefixo em maiúsculas (ex.: {@code DEMO-0007})
     * @param status       situação da conta (o gerador usa {@code ATIVA})
     * @param abertaEm     abertura da conta
     */
    public record Conta(String chave, String clienteChave, String numero, String status, Instant abertaEm) {
        /**
         * ID canônico, derivado da chave.
         *
         * @return {@link #idCanonico(String)} da chave
         */
        public UUID id() {
            return idCanonico(chave);
        }
    }

    /**
     * Dispositivo de demonstração.
     *
     * @param chave         chave estável, origem do UUID
     * @param fingerprint   identificador do dispositivo, com o prefixo da massa
     * @param os            sistema operacional
     * @param primeiraVezEm primeira vez visto
     */
    public record Dispositivo(String chave, String fingerprint, String os, Instant primeiraVezEm) {
        /**
         * ID canônico, derivado da chave.
         *
         * @return {@link #idCanonico(String)} da chave
         */
        public UUID id() {
            return idCanonico(chave);
        }
    }

    /**
     * Uso de um dispositivo por uma conta (relação N:M).
     *
     * @param contaChave       chave da conta
     * @param dispositivoChave chave do dispositivo
     * @param primeiroUso      primeiro uso do dispositivo pela conta
     * @param ultimoUso        último uso
     */
    public record Uso(String contaChave, String dispositivoChave, Instant primeiroUso, Instant ultimoUso) {
    }

    /**
     * Transação já avaliada: {@code regras}, {@code score} e {@code decisao} seguem o catálogo de regras.
     *
     * @param chave            chave estável, origem do UUID
     * @param origemChave      chave da conta de origem
     * @param destinoChave     chave da conta de destino
     * @param dispositivoChave chave do dispositivo usado
     * @param valor            valor
     * @param momento          momento da transação
     * @param canal            canal
     * @param regras           códigos das regras que dispararam
     * @param score            soma dos pesos, limitada a 100
     * @param decisao          {@code APROVAR}, {@code REVISAR} ou {@code BLOQUEAR}
     */
    public record Transacao(String chave, String origemChave, String destinoChave, String dispositivoChave,
                            BigDecimal valor, Instant momento, String canal,
                            List<String> regras, int score, String decisao) {
        /**
         * ID canônico, derivado da chave.
         *
         * @return {@link #idCanonico(String)} da chave
         */
        public UUID id() {
            return idCanonico(chave);
        }
    }

    /**
     * Momento em que a transação foi avaliada: logo depois de ocorrer.
     *
     * @param transacao transação gerada
     * @return o momento da transação mais 150 ms
     */
    public static Instant avaliadaEm(Transacao transacao) {
        return transacao.momento().plusMillis(150);
    }

    /**
     * UUID determinístico a partir da chave.
     *
     * @param chave chave estável do registro
     * @return UUID de nome (versão 3) de {@code "spd-demo:" + chave}
     */
    public static UUID idCanonico(String chave) {
        return UUID.nameUUIDFromBytes(("spd-demo:" + chave).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * IDs canônicos de tudo que o gerador cria, usados para limpar a carga anterior.
     *
     * @return UUIDs de clientes, contas, dispositivos e transações
     */
    public Set<UUID> todosOsIds() {
        Set<UUID> ids = new HashSet<>();
        clientes.forEach(c -> ids.add(c.id()));
        contas.forEach(c -> ids.add(c.id()));
        dispositivos.forEach(d -> ids.add(d.id()));
        transacoes.forEach(t -> ids.add(t.id()));
        return ids;
    }
}
