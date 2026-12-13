package br.ufg.inf.graphtransactionrisk.desktop.infra;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.RegraRisco;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Catálogo das cinco regras de risco ({@code VELOCIDADE}, {@code VALOR_ALTO}, {@code DISPOSITIVO_NOVO},
 * {@code DISPOSITIVO_COMPARTILHADO} e {@code CICLO}), com descrição e peso.
 *
 * <p>É gravado em {@code risk_rule} ao abrir o desktop, porque o integrador recusa uma decisão que cita
 * uma regra sem linha nessa tabela.
 */
public final class CatalogoRegras {

    /** Regra do catálogo. */
    record Entrada(String codigo, String descricao, int peso) {
    }

    static final List<Entrada> REGRAS = List.of(
            new Entrada("VELOCIDADE", "Conta de origem enviou 5 ou mais transações na última hora", 25),
            new Entrada("VALOR_ALTO", "Valor maior ou igual a R$ 5.000,00", 30),
            new Entrada("DISPOSITIVO_NOVO",
                    "Conta nunca usou o dispositivo ou o primeiro uso foi há menos de 24 horas", 20),
            new Entrada("DISPOSITIVO_COMPARTILHADO", "Dispositivo usado por 2 ou mais outras contas", 25),
            new Entrada("CICLO", "Transação fecha um ciclo de transferências de 3 a 5 contas em 7 dias", 40));

    private CatalogoRegras() {
    }

    /**
     * Insere as regras do catálogo que ainda não existem em {@code risk_rule}, numa transação.
     *
     * @param fabrica fábrica do banco, com o esquema já criado
     */
    public static void garantir(EntityManagerFactory fabrica) {
        try (EntityManager em = fabrica.createEntityManager()) {
            em.getTransaction().begin();
            Set<String> existentes = em.createQuery("select r.code from RegraRisco r", String.class)
                    .getResultList().stream().collect(Collectors.toSet());
            for (Entrada e : REGRAS) {
                if (!existentes.contains(e.codigo())) {
                    RegraRisco regra = new RegraRisco();
                    regra.setCode(e.codigo());
                    regra.setDescription(e.descricao());
                    regra.setWeight(e.peso());
                    em.persist(regra);
                }
            }
            em.getTransaction().commit();
        }
    }
}
