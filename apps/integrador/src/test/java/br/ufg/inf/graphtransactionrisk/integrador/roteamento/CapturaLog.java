package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import java.text.MessageFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/** Captura o que uma classe registra via System.Logger (que, sem outro provedor, vai para o JUL). */
public final class CapturaLog extends Handler implements AutoCloseable {

    public record Registro(Level nivel, String texto) {
    }

    private final Logger logger;
    private final Level nivelAnterior;
    public final List<Registro> registros = new CopyOnWriteArrayList<>();

    public CapturaLog(Class<?> classe) {
        logger = Logger.getLogger(classe.getName());
        nivelAnterior = logger.getLevel();
        logger.setLevel(Level.ALL);
        logger.addHandler(this);
    }

    @Override
    public void publish(LogRecord r) {
        String texto = r.getParameters() == null ? r.getMessage() : MessageFormat.format(r.getMessage(), r.getParameters());
        registros.add(new Registro(r.getLevel(), texto));
    }

    public List<String> textos(Level nivel) {
        return registros.stream().filter(r -> r.nivel().equals(nivel)).map(Registro::texto).toList();
    }

    @Override
    public void flush() {
    }

    @Override
    public void close() {
        logger.removeHandler(this);
        logger.setLevel(nivelAnterior);
    }
}
