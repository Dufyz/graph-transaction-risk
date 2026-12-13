package br.ufg.inf.graphtransactionrisk.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Ponto de entrada da risk-api. */
@SpringBootApplication
public class RiskApiApplication {

    /**
     * Sobe a aplicação.
     *
     * @param args argumentos da linha de comando
     */
    public static void main(String[] args) {
        SpringApplication.run(RiskApiApplication.class, args);
    }
}
