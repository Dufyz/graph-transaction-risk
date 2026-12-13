package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DadosTest {

    @Test
    void ids_aceitam_long_inteiro_double_inteiro_e_texto_numerico() {
        assertEquals(42L, Dados.id(Map.of("x", 42L), "x"));
        assertEquals(42L, Dados.id(Map.of("x", 42), "x"));
        assertEquals(42L, Dados.id(Map.of("x", 42.0), "x"));
        assertEquals(42L, Dados.id(Map.of("x", " 42 "), "x"));
        assertNull(Dados.idOpcional(Map.of(), "x"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "0", "-3", "4.5"})
    void ids_invalidos(String valor) {
        assertThrows(DadoInvalidoException.class, () -> Dados.id(Map.of("x", valor), "x"));
    }

    @Test
    void id_double_nao_inteiro_e_invalido() {
        assertThrows(DadoInvalidoException.class, () -> Dados.id(Map.of("x", 4.5), "x"));
    }

    @Test
    void texto_em_branco_conta_como_ausente() {
        assertNull(Dados.textoOpcional(Map.of("x", "  "), "x"));
        DadoInvalidoException e = assertThrows(DadoInvalidoException.class, () -> Dados.texto(Map.of("x", ""), "x"));
        assertTrue(e.getMessage().contains("x"));
    }

    @Test
    void datas_em_iso_8601() {
        assertEquals(Instant.parse("2026-11-27T14:03:22Z"), Dados.instante(Map.of("d", "2026-11-27T14:03:22Z"), "d"));
        assertNull(Dados.instanteOpcional(Map.of(), "d"));
        DadoInvalidoException e = assertThrows(DadoInvalidoException.class,
                () -> Dados.instante(Map.of("d", "27/11/2026"), "d"));
        assertTrue(e.getMessage().contains("27/11/2026"));
    }

    @Test
    void inteiros_aceitam_tipos_inteiros_double_sem_fracao_e_texto() {
        assertEquals(70, Dados.inteiro(Map.of("s", 70), "s"));
        assertEquals(70, Dados.inteiro(Map.of("s", (short) 70), "s"));
        assertEquals(70, Dados.inteiro(Map.of("s", (byte) 70), "s"));
        assertEquals(70, Dados.inteiro(Map.of("s", 70L), "s"));
        assertEquals(70, Dados.inteiro(Map.of("s", 70.0), "s"));
        assertEquals(-3, Dados.inteiro(Map.of("s", " -3 "), "s"));
        assertThrows(DadoInvalidoException.class, () -> Dados.inteiro(Map.of("s", 70.5), "s"));
        assertThrows(DadoInvalidoException.class, () -> Dados.inteiro(Map.of("s", 1e12), "s"));
        assertThrows(DadoInvalidoException.class, () -> Dados.inteiro(Map.of("s", -1e12), "s"));
        assertThrows(DadoInvalidoException.class, () -> Dados.inteiro(Map.of("s", "7.5"), "s"));
        DadoInvalidoException ausente = assertThrows(DadoInvalidoException.class, () -> Dados.inteiro(Map.of(), "s"));
        assertTrue(ausente.getMessage().contains("campo obrigatório ausente"), ausente.getMessage());
    }

    @Test
    void decimal_exato() {
        assertEquals(new BigDecimal("1500.00"), Dados.decimal(Map.of("v", "1500.00"), "v"));
        assertEquals(new BigDecimal("12.5"), Dados.decimal(Map.of("v", 12.5), "v"));
    }
}
