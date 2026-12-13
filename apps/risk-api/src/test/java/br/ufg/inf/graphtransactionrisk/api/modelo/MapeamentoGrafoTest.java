package br.ufg.inf.graphtransactionrisk.api.modelo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.neo4j.core.mapping.Neo4jMappingContext;
import org.springframework.data.neo4j.core.mapping.Neo4jPersistentEntity;
import org.springframework.data.neo4j.core.mapping.PropertyFilter;
import org.springframework.data.neo4j.core.mapping.RelationshipDescription;

class MapeamentoGrafoTest {

    private static Neo4jMappingContext contexto;

    @BeforeAll
    static void criaContexto() {
        contexto = new Neo4jMappingContext();
        contexto.setInitialEntitySet(Set.of(Cliente.class, Conta.class, Dispositivo.class, Transacao.class));
        contexto.initialize();
    }

    private static Map<String, RelationshipDescription> relacionamentos(Class<?> tipo) {
        return contexto.getRequiredPersistentEntity(tipo)
                .getRelationshipsInHierarchy(PropertyFilter.NO_FILTER).stream()
                .collect(Collectors.toMap(r -> r.getFieldName(), r -> r));
    }

    @Test
    void rotulosSeguemOModeloDoGrafo() {
        assertEquals("Customer", contexto.getRequiredPersistentEntity(Cliente.class).getPrimaryLabel());
        assertEquals("Account", contexto.getRequiredPersistentEntity(Conta.class).getPrimaryLabel());
        assertEquals("Device", contexto.getRequiredPersistentEntity(Dispositivo.class).getPrimaryLabel());
        assertEquals("Transaction", contexto.getRequiredPersistentEntity(Transacao.class).getPrimaryLabel());
    }

    @Test
    void idCanonicoEAChaveDeTodosOsNos() {
        for (Class<?> tipo : new Class<?>[] {Cliente.class, Conta.class, Dispositivo.class, Transacao.class}) {
            Neo4jPersistentEntity<?> entidade = contexto.getRequiredPersistentEntity(tipo);
            assertEquals("id", entidade.getRequiredIdProperty().getPropertyName(), tipo.getSimpleName());
            assertFalse(entidade.isUsingInternalIds(), tipo.getSimpleName());
        }
    }

    @Test
    void clientePossuiContas() {
        RelationshipDescription owns = relacionamentos(Cliente.class).get("contas");

        assertEquals("OWNS", owns.getType());
        assertTrue(owns.isOutgoing());
        assertEquals("Account", owns.getTarget().getPrimaryLabel());
    }

    @Test
    void contaUsaDispositivoComPropriedadesNoRelacionamento() {
        RelationshipDescription uso = relacionamentos(Conta.class).get("dispositivos");

        assertEquals("USES_DEVICE", uso.getType());
        assertTrue(uso.isOutgoing());
        assertTrue(uso.hasRelationshipProperties());
        assertEquals("Device", uso.getTarget().getPrimaryLabel());
    }

    @Test
    void transacaoLigaContaDeOrigemEContaDeDestino() {
        Map<String, RelationshipDescription> relacionamentos = relacionamentos(Transacao.class);
        RelationshipDescription sent = relacionamentos.get("origem");
        RelationshipDescription receivedBy = relacionamentos.get("destino");

        assertEquals("SENT", sent.getType());
        assertTrue(sent.isIncoming());
        assertEquals("Account", sent.getTarget().getPrimaryLabel());
        assertEquals("RECEIVED_BY", receivedBy.getType());
        assertTrue(receivedBy.isOutgoing());
        assertEquals("Account", receivedBy.getTarget().getPrimaryLabel());
    }
}
