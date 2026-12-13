package br.ufg.inf.graphtransactionrisk.api.risco;

import br.ufg.inf.graphtransactionrisk.riskengine.ConsultasGrafo;
import br.ufg.inf.graphtransactionrisk.riskengine.MotorRisco;
import java.time.Duration;
import java.util.concurrent.Executors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Configuração do motor de risco. */
@Configuration
public class ConfiguracaoMotorRisco {

    /**
     * Motor com as regras padrão. O tempo limite vem de {@code risco.tempo-limite-ms}
     * (padrão: o do motor, 300 ms) para poder ser ajustado em ambientes lentos, como o CI.
     *
     * @param consultas     consultas ao grafo usadas pelas regras
     * @param tempoLimiteMs tempo limite da avaliação, em milissegundos
     * @return o motor de risco
     */
    @Bean
    public MotorRisco motorRisco(ConsultasGrafo consultas,
            @Value("${risco.tempo-limite-ms:300}") long tempoLimiteMs) {
        return new MotorRisco(MotorRisco.padrao(consultas).regras(), Duration.ofMillis(tempoLimiteMs),
                MotorRisco.LIMITE_REVISAR_PADRAO, MotorRisco.LIMITE_BLOQUEAR_PADRAO,
                Executors.newVirtualThreadPerTaskExecutor());
    }
}
