package br.ufg.inf.graphtransactionrisk.riskengine;

import java.time.Instant;
import java.util.Optional;

public class ConsultasGrafoFake implements ConsultasGrafo {

    public long transacoesEnviadas;
    public Instant primeiroUsoDispositivo;
    public long outrasContasNoDispositivo;
    public boolean existeCaminho;

    public String ultimaConta;
    public String ultimaContaFinal;
    public String ultimoDispositivo;
    public Instant ultimoDesde;
    public Instant ultimoAte;
    public int ultimoMinTransferencias;
    public int ultimoMaxTransferencias;

    @Override
    public long transacoesEnviadas(String contaId, Instant desde, Instant ate) {
        ultimaConta = contaId;
        ultimoDesde = desde;
        ultimoAte = ate;
        return transacoesEnviadas;
    }

    @Override
    public Optional<Instant> primeiroUsoDispositivo(String contaId, String dispositivoId) {
        ultimaConta = contaId;
        ultimoDispositivo = dispositivoId;
        return Optional.ofNullable(primeiroUsoDispositivo);
    }

    @Override
    public long outrasContasNoDispositivo(String contaId, String dispositivoId) {
        ultimaConta = contaId;
        ultimoDispositivo = dispositivoId;
        return outrasContasNoDispositivo;
    }

    @Override
    public boolean existeCaminho(String contaInicialId, String contaFinalId, Instant desde,
            int minTransferencias, int maxTransferencias) {
        ultimaConta = contaInicialId;
        ultimaContaFinal = contaFinalId;
        ultimoDesde = desde;
        ultimoMinTransferencias = minTransferencias;
        ultimoMaxTransferencias = maxTransferencias;
        return existeCaminho;
    }
}
