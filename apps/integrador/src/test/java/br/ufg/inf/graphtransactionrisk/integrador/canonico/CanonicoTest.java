package br.ufg.inf.graphtransactionrisk.integrador.canonico;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CanonicoTest {

    private static final UUID ID = UUID.fromString("6f1d2e3c-4b5a-4968-8776-a5b4c3d2e1f0");
    private static final Instant CRIADO = Instant.parse("2026-11-27T15:10:00Z");

    @Test
    void address_exige_todos_os_campos() {
        assertThrows(NullPointerException.class, () -> new Address(null, "1", "c", "GO", "1"));
        assertThrows(NullPointerException.class, () -> new Address("r", null, "c", "GO", "1"));
        assertThrows(NullPointerException.class, () -> new Address("r", "1", null, "GO", "1"));
        assertThrows(NullPointerException.class, () -> new Address("r", "1", "c", null, "1"));
        assertThrows(NullPointerException.class, () -> new Address("r", "1", "c", "GO", null));
    }

    @Test
    void address_e_objeto_de_valor_igualdade_pelos_campos() {
        assertEquals(new Address("Rua 10", "250", "Goiânia", "GO", "74000-000"),
                new Address("Rua 10", "250", "Goiânia", "GO", "74000-000"));
        assertNotEquals(new Address("Rua 10", "250", "Goiânia", "GO", "74000-000"),
                new Address("Rua 10", "251", "Goiânia", "GO", "74000-000"));
    }

    @Test
    void customer_aceita_endereco_nulo_e_compara_o_endereco() {
        Address endereco = new Address("Rua 10", "250", "Goiânia", "GO", "74000-000");
        assertNull(new Customer(ID, "Maria", "1", CRIADO, null).address());
        assertEquals(endereco, new Customer(ID, "Maria", "1", CRIADO, endereco).address());
        assertNotEquals(new Customer(ID, "Maria", "1", CRIADO, null), new Customer(ID, "Maria", "1", CRIADO, endereco));
    }

    @Test
    void risk_decision_copia_as_regras_e_aceita_lista_nula() {
        List<String> regras = new ArrayList<>(List.of("CICLO"));
        RiskDecision decisao = new RiskDecision(ID, 40, "REVISAR", CRIADO, regras);
        regras.add("VALOR_ALTO");

        assertEquals(List.of("CICLO"), decisao.rules(), "cópia defensiva");
        assertThrows(UnsupportedOperationException.class, () -> decisao.rules().add("X"));
        assertEquals(List.of(), new RiskDecision(ID, 0, "APROVAR", CRIADO, null).rules());
        assertThrows(NullPointerException.class,
                () -> new RiskDecision(ID, 0, "APROVAR", CRIADO, Arrays.asList("CICLO", null)));
    }
}
