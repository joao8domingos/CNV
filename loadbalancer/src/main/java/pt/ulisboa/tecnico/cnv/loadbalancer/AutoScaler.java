package pt.ulisboa.tecnico.cnv.loadbalancer;

import java.util.Comparator;
import java.util.LinkedList;
import java.util.List;

public class AutoScaler implements Runnable{

    private final InstanceManager instanceManager;

    private static final double CPU_HIGH      = 0.80;  // 80% -> gatilho scale-up
    private static final double CPU_CRITICAL  = 0.90;  // 90% -> scale-up agressivo
    private static final double CPU_LOW       = 0.30;  // 30% -> gatilho scale-down
    private static final double CPU_SAFE_PRED = 0.60;  // CPU estimada após redistribuição

    private static final long COMPLEXITY_HIGH     = 20_000L;  // 20s acumulados -> alto
    private static final long COMPLEXITY_CRITICAL = 30_000L;  // 30s acumulados -> crítico  
    private static final long COMPLEXITY_LOW      = 3_000L;   // <3s acumulados -> leve
    private static final long COMPLEXITY_INTERMEDIATE = 10_000L;

    private static final int LAMBDA_RATE_HIGH = 5;

    private static final long COOLDOWN_UP   = 120_000L; // 2 min entre scale-ups
    private static final long COOLDOWN_DOWN = 300_000L; // 5 min entre scale-downs
    private static final long CHECK_INTERVAL = 60_000L; // ciclo do AS

    private static final long CLOUDWATCH_LAG = 300_000L; // 5 min

    private static final int MIN_WORKERS = 1;
    private static final int MAX_WORKERS = 10;

    private long lastScaleUpTime   = 0;
    private long lastScaleDownTime = 0;
    private final LinkedList<Double> cpuHistory = new LinkedList<>();
    private double latestCloudWatchCpu = 0.0; // 0-100
    private int workersAntesDoUltimoScaleUp = 0;
    private long lastCloudWatch = 0;

    public AutoScaler(InstanceManager instanceManager) {
        this.instanceManager = instanceManager;
    }

    @Override
    public void run() {
        while (true) {
            try {
                double previousCpu = latestCloudWatchCpu;
                latestCloudWatchCpu = instanceManager.getClusterAverageCpu();

                if (Math.abs(latestCloudWatchCpu - previousCpu) > 0.01) {
                    lastCloudWatch = System.currentTimeMillis();
                    synchronized (this) {
                        cpuHistory.addLast(latestCloudWatchCpu);
                        if (cpuHistory.size() > 10) { // guardar últimos 10 valores (~50 min)
                            cpuHistory.removeFirst();
                        }
                    }
                }
                //instanceManager.start();
                instanceManager.refreshInstances();
                avaliar();
                Thread.sleep(CHECK_INTERVAL);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                System.err.println("[AS] Erro no ciclo: " + e.getMessage());
            }
        }
    }

    private synchronized void avaliar() {
        long agora = System.currentTimeMillis();
        List<WorkerInstance> workers = instanceManager.getAvailableWorkers();
        int nWorkers = workers.size();

        long totalRequests   = workers.stream().mapToLong(WorkerInstance::getActiveRequests).sum();
        long totalComplexity = workers.stream().mapToLong(WorkerInstance::getAccumulatedComplexity).sum();
        long complexityPorWorker = nWorkers > 0 ? totalComplexity / nWorkers : 0;

        double cpuCW   = latestCloudWatchCpu / 100.0;  // converte para 0.0-1.0
        //int lambdaRate = instanceManager.getLambdaInvocationsPerMinute();
        int lambdaRate = instanceManager.getActiveLambdas();

        // CPU efetivo: corrigir o lag do CloudWatch se lançámos VMs recentemente
        double cpuEfetivo = cpuEfetivo(cpuCW, nWorkers, agora);

        System.out.printf("Ciclo — workers=%d, cpuCW=%.1f%%, cpuEf=%.1f%%, complexidade/worker=%d, lambda=%d/min%n", nWorkers, cpuCW * 100, cpuEfetivo * 100, complexityPorWorker, lambdaRate);

        //  SCALE UP 
        if (avaliarScaleUp(agora, nWorkers, cpuEfetivo, complexityPorWorker, totalRequests, lambdaRate)) {
            return; // nunca scale-up e scale-down no mesmo ciclo
        }

        //  SCALE DOWN 
        avaliarScaleDown(agora, nWorkers, cpuEfetivo, complexityPorWorker, lambdaRate);
    }

    private synchronized boolean detectingAscendentTendency() {
        
        if (this.cpuHistory.size() < 3) {
            return false;
        }

        // ultimas2 = historicosCpu.últimas(2)
        int tamanho = cpuHistory.size();
        double antepenultima = cpuHistory.get(tamanho - 3);
        double penultima = cpuHistory.get(tamanho - 2);
        double ultima = cpuHistory.get(tamanho - 1);

        double limiteCpuMetade = CPU_HIGH * 100;

        // retornar ultimas2[0] > CPU_HIGH/2 AND ultimas2[1] > ultimas2[0] AND ultimas2[1] > CPU_HIGH*0.9
        return (antepenultima > limiteCpuMetade) && (ultima > penultima) && (penultima > antepenultima);
    }


    private boolean avaliarScaleUp(long agora, int nWorkers, double cpuEfetivo, long complexityPorWorker, long totalRequests, int lambdaRate) {

        // Guards globais
        if (instanceManager.hasPendingLaunches()) {
            System.out.printf("Scale-up bloqueado: VMs a arrancar.");
            return false;
        }
        if ((agora - lastScaleUpTime) < COOLDOWN_UP) {
            System.out.printf("Scale-up bloqueado: cooldown (%ds restam).", (COOLDOWN_UP - (agora - lastScaleUpTime)) / 1000);
            return false;
        }
        if (nWorkers >= MAX_WORKERS) {
            return false;
        }

        // Cenário 1: CPU alto E carga real justifica
        // Rejeitar se a complexity por worker for baixa (pico fantasma / burst curto)
        boolean cenario1 = false;
        if (cpuEfetivo > CPU_HIGH) {
            if (complexityPorWorker < COMPLEXITY_INTERMEDIATE) {
                System.out.printf("Cenário 1 rejeitado: CPU alto (%.1f%%) mas complexity baixa (%d ms/worker) — pico passageiro.",
                    cpuEfetivo * 100, complexityPorWorker);
            } else if (totalRequests <= nWorkers && complexityPorWorker < COMPLEXITY_HIGH) {
                System.out.printf("Cenário 1 rejeitado: CPU alto mas tráfego acomodado (%d req ≤ %d workers, complexity=%d ms/worker moderada).", totalRequests, nWorkers, complexityPorWorker);
            } else {
                System.out.printf("Cenário 1: CPU=%.1f%% > %.0f%%, complexity=%d ms/worker, requests=%d.",
                    cpuEfetivo * 100, CPU_HIGH * 100, complexityPorWorker, totalRequests);
                cenario1 = true;
            }
        }

        //Cenário 2: Complexity acumulada crítica (métrica em tempo real)
        boolean cenario2 = complexityPorWorker > COMPLEXITY_HIGH;
        if (cenario2) {
            System.out.printf("Cenário 2: complexity=%d ms/worker > %d.", complexityPorWorker, COMPLEXITY_HIGH);
        }

        //Cenário 3: Lambda rate alto (indica burst incoming)
        boolean cenario3 = lambdaRate > LAMBDA_RATE_HIGH;
        if (cenario3) {
            System.out.printf("Cenário 3: lambdaRate=%d > %d.", lambdaRate, LAMBDA_RATE_HIGH);
        }

        boolean tendenciaRelevante = detectingAscendentTendency() && (latestCloudWatchCpu / 100.0) > (CPU_HIGH * 0.85); 

        // Decisão base: tendência sozinha NÃO escala
        boolean deveEscalar = cenario1 || cenario2 || cenario3;

        if (!deveEscalar) 
            return false;

        // Agressividade: tendência relevante + outro cenário activo -> +2 em vez de +1
        boolean critico = (cpuEfetivo > CPU_CRITICAL && complexityPorWorker > COMPLEXITY_CRITICAL) || lambdaRate > 2 * LAMBDA_RATE_HIGH || (tendenciaRelevante && (cenario1 || cenario2)); // já há motivo E está a crescer

        int nAdicionar = critico ? 2 : 1;

        int drain_vms = 0;
        List<WorkerInstance> emDrain = instanceManager.getDrainingWorkers();
        if (!emDrain.isEmpty()) {
            for (WorkerInstance w : emDrain) {
                w.cancelDrain();
                System.out.println("[AS] Worker " + w.getInstanceId() + " reactivado em vez de lançar VM nova.");

                if (++drain_vms >= nAdicionar) {
                    break;
                }
            }
        } 
        
        int lancadas = drain_vms;
        for (int i = 0; i < (nAdicionar - drain_vms) && (nWorkers + drain_vms + i) < MAX_WORKERS; i++) {
            if (instanceManager.launchInstance()) {
                lancadas++;
                System.out.printf("Instância %d/%d lançada.", i + 1, nAdicionar - drain_vms);
            }
        }

        if (lancadas > 0) {
            lastScaleUpTime = agora;
            workersAntesDoUltimoScaleUp = nWorkers;
            
            System.out.printf("Scale-up concluído: %d instância(s) lançada(s).", lancadas);
            return true;
        }
        return false;
    }


    private void avaliarScaleDown(long agora, int nWorkers, double cpuEfetivo, long complexityPorWorker, int lambdaRate) {
        if (nWorkers <= MIN_WORKERS) 
            return;

        if ((agora - lastScaleDownTime) < COOLDOWN_DOWN) 
            return;

        if ((agora - lastScaleUpTime)   < COOLDOWN_DOWN) 
            return;

        if (instanceManager.hasPendingLaunches()) 
            return;

        // Só scale-down se TODOS os sinais estão baixos
        boolean cpuBaixa = cpuEfetivo < CPU_LOW;
        boolean complexityBaixa = complexityPorWorker < COMPLEXITY_LOW;
        boolean lambdaBaixo = lambdaRate <= LAMBDA_RATE_HIGH / 2;
        boolean tendenciaBaixa = !detectingAscendentTendency();

        if (!cpuBaixa || !complexityBaixa || !lambdaBaixo || !tendenciaBaixa) {
            System.out.printf("Scale-down bloqueado: cpu=%.1f%%, complexity=%d, lambda=%d, tendencia=%s.", cpuEfetivo * 100, complexityPorWorker, lambdaRate, tendenciaBaixa ? "estável" : "ascendente");
            return;
        }

        WorkerInstance alvo = instanceManager.getLeastLoadedWorker();

        if (alvo != null) {
            System.out.printf("Scale-down: a fazer drain de %s.", alvo.getInstanceId());
            drainWorker(alvo);
            lastScaleDownTime = agora;
        }
    }


    private double cpuEfetivo(double cpuCW, int nWorkersAtuais, long agora) {
        if (lastScaleUpTime == 0) {
            return cpuCW;
        }

        if (lastCloudWatch > lastScaleUpTime) {
            return cpuCW;
        }
    
        int antes = Math.max(1, workersAntesDoUltimoScaleUp); // snapshot real
        double cpuEstimada = cpuCW * antes / (double) nWorkersAtuais;
    
        System.out.printf("CloudWatch stale (último datapoint anterior ao scale-up): cpuCW=%.1f%% -> cpuEst=%.1f%% (%d→%d workers)%n",
            cpuCW * 100, cpuEstimada * 100, antes, nWorkersAtuais);
    
        return Math.min(cpuCW, cpuEstimada); // se CW já baixou sozinho, respeitar
    }

    


    private void drainWorker(WorkerInstance worker) {
        instanceManager.markDraining(worker.getInstanceId());
    
        new Thread(() -> {
            System.out.println("[AS] A aguardar que " + worker.getInstanceId() + " fique sem requests...");
            
            try {
                worker.waitUntilIdleOrCancelled();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
    
            if (worker.isDrainCancelled()) {
                System.out.println("[AS] Drain cancelado para " + worker.getInstanceId() + " — worker reactivado.");
                return;
            }
    
            System.out.println("[AS] Worker " + worker.getInstanceId() + " sem requests — a terminar.");
            instanceManager.terminateInstance(worker.getInstanceId());
        }, "drain-" + worker.getInstanceId()).start();
    }



    
}
