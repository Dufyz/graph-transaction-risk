package br.ufg.inf.graphtransactionrisk.desktop.modelo;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;

/**
 * Chave composta de {@link UsoDispositivo}: conta e dispositivo.
 */
@Embeddable
public class UsoDispositivoId implements Serializable {

    @Column(name = "account_id")
    private Long contaId;

    @Column(name = "device_id")
    private Long dispositivoId;

    /** Construtor sem argumentos exigido pelo JPA. */
    public UsoDispositivoId() { }

    /**
     * Cria a chave de um vínculo.
     *
     * @param contaId identificador da conta
     * @param dispositivoId identificador do dispositivo
     */
    public UsoDispositivoId(Long contaId, Long dispositivoId) {
        this.contaId = contaId;
        this.dispositivoId = dispositivoId;
    }

    public Long getContaId() { return contaId; }
    public Long getDispositivoId() { return dispositivoId; }

    /**
     * Duas chaves são iguais quando têm a mesma conta e o mesmo dispositivo.
     */
    @Override
    public boolean equals(Object o) {
        return o instanceof UsoDispositivoId outro
                && Objects.equals(contaId, outro.contaId)
                && Objects.equals(dispositivoId, outro.dispositivoId);
    }

    /**
     * Código de hash coerente com {@link #equals(Object)}.
     */
    @Override
    public int hashCode() {
        return Objects.hash(contaId, dispositivoId);
    }
}
