package com.lnv.turnodigital;

import java.util.Arrays;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;

/**
 * Hito 3 (Semana 12 · Ficha 03 Parte A):
 * Consolidación paralela de estadísticas de atención mediante Fork/Join (RecursiveTask)
 * comparada con su referencia secuencial midiendo tiempos con System.nanoTime().
 */
public class EstadisticasForkJoin {

    /**
     * Resultado parcial inmutable para combinar subtareas sin contención sobre estado mutable.
     */
    public record ResumenAtenciones(
            long totalRegistros,
            long totalSegundosAtencion,
            long cantidadPreferenciales,
            long cantidadRegulares,
            int maxDuracionSegundos) {

        public ResumenAtenciones combinar(ResumenAtenciones otro) {
            return new ResumenAtenciones(
                    this.totalRegistros + otro.totalRegistros,
                    this.totalSegundosAtencion + otro.totalSegundosAtencion,
                    this.cantidadPreferenciales + otro.cantidadPreferenciales,
                    this.cantidadRegulares + otro.cantidadRegulares,
                    Math.max(this.maxDuracionSegundos, otro.maxDuracionSegundos)
            );
        }
    }

    /**
     * Tarea divisible sobre intervalos semiabiertos [inicio, fin).
     * Datos codificados en arreglos primitivos para minimizar sobrecarga de GC en lotes grandes:
     * duraciones[i] = duración en segundos, prioridades[i] = 1 (PREFERENCIAL) o 0 (REGULAR).
     */
    public static class ConsolidacionTarea extends RecursiveTask<ResumenAtenciones> {
        private final int[] duraciones;
        private final byte[] prioridades;
        private final int inicio;
        private final int fin;
        private final int umbral;

        public ConsolidacionTarea(int[] duraciones, byte[] prioridades, int inicio, int fin, int umbral) {
            this.duraciones = duraciones;
            this.prioridades = prioridades;
            this.inicio = inicio;
            this.fin = fin;
            this.umbral = umbral;
        }

        @Override
        protected ResumenAtenciones compute() {
            if (fin - inicio <= umbral) {
                long segTotal = 0;
                long prefs = 0;
                long regs = 0;
                int maxDur = 0;
                for (int i = inicio; i < fin; i++) {
                    int dur = duraciones[i];
                    // Carga aritmética ligera representativa de ponderación SLA por registro
                    int ponderado = (dur * 3 + (i % 7)) / 3;
                    segTotal += ponderado;
                    if (prioridades[i] == 1) {
                        prefs++;
                    } else {
                        regs++;
                    }
                    if (dur > maxDur) {
                        maxDur = dur;
                    }
                }
                return new ResumenAtenciones(fin - inicio, segTotal, prefs, regs, maxDur);
            }

            int mitad = inicio + (fin - inicio) / 2;
            ConsolidacionTarea izq = new ConsolidacionTarea(duraciones, prioridades, inicio, mitad, umbral);
            ConsolidacionTarea der = new ConsolidacionTarea(duraciones, prioridades, mitad, fin, umbral);

            izq.fork();
            ResumenAtenciones resDer = der.compute();
            ResumenAtenciones resIzq = izq.join();
            return resIzq.combinar(resDer);
        }
    }

    public static ResumenAtenciones calcularSecuencial(int[] duraciones, byte[] prioridades) {
        long segTotal = 0;
        long prefs = 0;
        long regs = 0;
        int maxDur = 0;
        for (int i = 0; i < duraciones.length; i++) {
            int dur = duraciones[i];
            int ponderado = (dur * 3 + (i % 7)) / 3;
            segTotal += ponderado;
            if (prioridades[i] == 1) {
                prefs++;
            } else {
                regs++;
            }
            if (dur > maxDur) {
                maxDur = dur;
            }
        }
        return new ResumenAtenciones(duraciones.length, segTotal, prefs, regs, maxDur);
    }

    public static void ejecutarComparativa(int totalRegistros) {
        int[] duraciones = new int[totalRegistros];
        byte[] prioridades = new byte[totalRegistros];
        Arrays.setAll(duraciones, i -> 60 + (i % 300));
        for (int i = 0; i < totalRegistros; i++) {
            prioridades[i] = (byte) (i % 5 == 0 ? 1 : 0);
        }

        int nucleos = Runtime.getRuntime().availableProcessors();
        final int warmups = 3;
        final int repeticiones = 5;
        int[] umbrales = {1_000, 10_000, 50_000, 150_000};

        ForkJoinPool pool = new ForkJoinPool(nucleos);
        try {
            // Calentamiento previo de la JVM (JIT) antes de medir tiempos reales
            for (int w = 0; w < warmups; w++) {
                calcularSecuencial(duraciones, prioridades);
                pool.invoke(new ConsolidacionTarea(duraciones, prioridades, 0, totalRegistros, 50_000));
            }

            System.out.println("--------------------------------------------------------------------");
            System.out.printf("PRUEBA FORK/JOIN · Consolidación de %,d registros de atención%n", totalRegistros);
            System.out.printf("Entorno: Java %s | SO: %s | Núcleos: %d | Pool: ForkJoinPool(%d) | Reps: %d%n",
                    System.getProperty("java.version"), System.getProperty("os.name"), nucleos, nucleos, repeticiones);

            for (int umbral : umbrales) {
                double[] tiemposSeqMs = new double[repeticiones];
                double[] tiemposParMs = new double[repeticiones];
                ResumenAtenciones ref = null;

                for (int r = 0; r < repeticiones; r++) {
                    // Alternancia de orden para evitar sesgos térmicos o de planificación
                    if (r % 2 == 0) {
                        long t0 = System.nanoTime();
                        ResumenAtenciones s = calcularSecuencial(duraciones, prioridades);
                        tiemposSeqMs[r] = (System.nanoTime() - t0) / 1_000_000.0;

                        long t1 = System.nanoTime();
                        ResumenAtenciones p = pool.invoke(new ConsolidacionTarea(duraciones, prioridades, 0, totalRegistros, umbral));
                        tiemposParMs[r] = (System.nanoTime() - t1) / 1_000_000.0;

                        if (!p.equals(s)) {
                            throw new IllegalStateException("Discrepancia en Fork/Join con umbral " + umbral);
                        }
                        ref = s;
                    } else {
                        long t1 = System.nanoTime();
                        ResumenAtenciones p = pool.invoke(new ConsolidacionTarea(duraciones, prioridades, 0, totalRegistros, umbral));
                        tiemposParMs[r] = (System.nanoTime() - t1) / 1_000_000.0;

                        long t0 = System.nanoTime();
                        ResumenAtenciones s = calcularSecuencial(duraciones, prioridades);
                        tiemposSeqMs[r] = (System.nanoTime() - t0) / 1_000_000.0;

                        if (!p.equals(s)) {
                            throw new IllegalStateException("Discrepancia en Fork/Join con umbral " + umbral);
                        }
                        ref = s;
                    }
                    System.out.printf("  [U=%,7d | Rep %d] Seq=%.4f ms | Par=%.4f ms | Igualdad=EXACTA%n",
                            umbral, r + 1, tiemposSeqMs[r], tiemposParMs[r]);
                }

                double medSeq = calcularMediana(tiemposSeqMs);
                double medPar = calcularMediana(tiemposParMs);
                double speedup = medSeq / medPar;
                int hojas = contarHojasBinarias(totalRegistros, umbral);
                System.out.printf("RESUMEN [U=%,7d | Hojas=%4d] Mediana Seq=%.4f ms | Mediana Par=%.4f ms | Speedup=%.2fx | %s%n",
                        umbral, hojas, medSeq, medPar, speedup, ref);
            }
        } finally {
            pool.shutdown();
        }
    }

    private static double calcularMediana(double[] valores) {
        double[] copia = Arrays.copyOf(valores, valores.length);
        Arrays.sort(copia);
        int m = copia.length / 2;
        return (copia.length % 2 == 0) ? (copia[m - 1] + copia[m]) / 2.0 : copia[m];
    }

    private static int contarHojasBinarias(int longitud, int umbral) {
        if (longitud <= umbral) return 1;
        int mitad = longitud / 2;
        return contarHojasBinarias(mitad, umbral) + contarHojasBinarias(longitud - mitad, umbral);
    }

    public static void main(String[] args) {
        ejecutarComparativa(50_000);
        ejecutarComparativa(1_500_000);
    }
}
