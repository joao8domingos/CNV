package pt.ulisboa.tecnico.cnv.loadbalancer;

import software.amazon.awssdk.auth.credentials.EnvironmentVariableCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.*;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.cloudwatch.model.Datapoint;
import software.amazon.awssdk.services.cloudwatch.model.Dimension;
import software.amazon.awssdk.services.cloudwatch.model.GetMetricStatisticsRequest;
import software.amazon.awssdk.services.cloudwatch.model.Statistic;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import software.amazon.awssdk.services.cloudwatch.model.GetMetricStatisticsResponse;
import java.time.Duration;


public class InstanceManager {

    private static final Region AWS_REGION    = Region.US_EAST_1;
    private static final String AMI_ID        = System.getenv("CNV_AMI_ID");
    private static final String KEY_NAME      = System.getenv("CNV_KEY_NAME");
    private static final String SEC_GROUP_ID  = System.getenv("CNV_SEC_GROUP");
    private static final String INSTANCE_TYPE = "t3.micro";
    private static final int    WORKER_PORT   = 8000;

    private final Ec2Client ec2;
    private final CloudWatchClient cloudWatch;

    private ConcurrentHashMap<String, WorkerInstance> workers = new ConcurrentHashMap<>();
    private final Set<String> pendingLaunches = ConcurrentHashMap.newKeySet();
    private final AtomicInteger activeLambdas = new AtomicInteger(0);

    private static final long OBS_TIME = 1000L * 60 * 20; // 20 minutos


    public InstanceManager() {
        this.ec2 = Ec2Client.builder()
            .region(AWS_REGION)
            .credentialsProvider(EnvironmentVariableCredentialsProvider.create())
            .build();

        this.cloudWatch = CloudWatchClient.builder()
            .region(AWS_REGION)
            .credentialsProvider(EnvironmentVariableCredentialsProvider.create())
            .build();
    }

    public void start() {
        refreshInstances();
        System.out.println("[IM] " + workers.size() + " VMs worker encontradas.");
    }

    // Atualizar lista de VMs ativas — chamado periodicamente pelo AS
    public void refreshInstances() {
        Set<String> runningIds = new HashSet<>();

        for (Reservation r : ec2.describeInstances().reservations()) {
            for (Instance i : r.instances()) {
                if ("running".equals(i.state().nameAsString()) && i.imageId().equals(AMI_ID) && i.publicIpAddress() != null) {
                    runningIds.add(i.instanceId());
                    // Preserve existing WorkerInstance (with its live load counters); only create if new
                    workers.computeIfAbsent(i.instanceId(), id -> new WorkerInstance(id, i.publicIpAddress(), WORKER_PORT));
                }
            }
        }

        // Remove workers that are no longer running on EC2
        workers.keySet().retainAll(runningIds);
    }

    public List<WorkerInstance> getAvailableWorkers() {
        return workers.values().stream()
            .filter(w -> !w.isDraining())
            .collect(java.util.stream.Collectors.toList());
    }

    public WorkerInstance getLeastLoadedWorker() {
        return workers.values().stream()
            .filter(w -> !w.isDraining())
            .min(Comparator.comparingLong(WorkerInstance::getAccumulatedComplexity))
            .orElse(null);
            //.orElseThrow(() -> new RuntimeException("No available workers"));
    }

    public void addLoad(String workerId, long complexity) {
        WorkerInstance worker = workers.get(workerId);

        if (worker != null) {
            worker.addRequest(complexity);
        }
    }

    public void completeLoad(String workerId, long complexity) {
        WorkerInstance worker = workers.get(workerId);

        if (worker != null) {
            worker.completeRequest(complexity);
        }
    }

    // Lançar nova VM (chamado pelo AS)
    public boolean launchInstance() {
        try {
            RunInstancesResponse response = ec2.runInstances(b -> b
                .imageId(AMI_ID)
                .instanceType(InstanceType.fromValue(INSTANCE_TYPE))
                .minCount(1)
                .maxCount(1)
                .keyName(KEY_NAME)
                .securityGroupIds(SEC_GROUP_ID));

            String id = response.instances().get(0).instanceId();
            System.out.println("[IM] Nova VM lançada: " + id);

            pendingLaunches.add(id);

            // Aguardar que fique running e adicionar à lista
            new Thread(() -> waitAndRegister(id)).start();
            return true;

        } catch (Exception e) {
            System.err.println("[IM] Erro ao lançar VM: " + e.getMessage());
            return false;
        }
    }

    // Esperar que a VM fique running e regista-a como worker
    private void waitAndRegister(String instanceId) {
        try {
            // Aguardar até ficar running — com timeout de 5 minutos
            ec2.waiter().waitUntilInstanceRunning( b -> b.instanceIds(instanceId), o -> o.waitTimeout(Duration.ofMinutes(5)));

            // Obter IP público
            Instance instance = ec2.describeInstances(b -> b.instanceIds(instanceId))
                .reservations().get(0).instances().get(0);
            String ip = instance.publicIpAddress();

            if (ip == null) {
                System.err.println("[IM] VM " + instanceId + " sem IP público após arranque — a abandonar.");
                return;
            }

            // Aguardar que o WebServer esteja pronto (até 2 minutos)
            long deadline = System.currentTimeMillis() + 120_000L;
            boolean ready = false;
            while (System.currentTimeMillis() < deadline) {
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                        new java.net.URL("http://" + ip + ":" + WORKER_PORT + "/").openConnection();
                    c.setConnectTimeout(2000);
                    c.setReadTimeout(2000);
                    int code = c.getResponseCode();
                    if (code == 200) {
                        ready = true;
                        break;
                    }
                } catch (java.io.IOException ignored) {}
                Thread.sleep(3000);
            }

            if (!ready) {
                System.err.println("[IM] VM " + instanceId + " não respondeu em 2 min — registada mesmo assim.");
            }

            workers.put(instanceId, new WorkerInstance(instanceId, ip, WORKER_PORT));
            System.out.println("[IM] VM " + instanceId + " registada com IP " + ip);

        } catch (Exception e) {
            System.err.println("[IM] Erro ao registar VM " + instanceId + ": " + e.getMessage());
        } finally {
            pendingLaunches.remove(instanceId);
        }
    }


    // Terminar VM (chamado pelo AS)
    public boolean terminateInstance(String instanceId) {
        try {
            ec2.terminateInstances(b -> b.instanceIds(instanceId)); 

            workers.remove(instanceId);
            System.out.println("[IM] VM terminada: " + instanceId);

            return true;
        } catch (Exception e) {
            System.err.println("[IM] Erro ao terminar VM: " + e.getMessage());
            return false;
        }
    }

    public int getWorkerCount() {
        return workers.size();
    }

    public double[] getClusterCpuUsage() {
        List<WorkerInstance> activeWorkers = getAvailableWorkers();

        if (activeWorkers.isEmpty()) return new double[0];

        double[] cpuPerWorker = new double[activeWorkers.size()];
        Instant endTime   = Instant.now();
        Instant startTime = endTime.minus(15, ChronoUnit.MINUTES);

        for (int idx = 0; idx < activeWorkers.size(); idx++) {
            WorkerInstance worker = activeWorkers.get(idx);
            try {
                GetMetricStatisticsRequest request = GetMetricStatisticsRequest.builder()
                    .namespace("AWS/EC2")
                    .metricName("CPUUtilization")
                    .dimensions(Dimension.builder()
                        .name("InstanceId")
                        .value(worker.getInstanceId())
                        .build())
                    .startTime(startTime)
                    .endTime(endTime)
                    .period(300)
                    .statistics(Statistic.AVERAGE)
                    .build();

                GetMetricStatisticsResponse response = cloudWatch.getMetricStatistics(request);
                List<Datapoint> datapoints = response.datapoints();

                if (!datapoints.isEmpty()) {
                    // ponto mais recente
                    double latest = datapoints.stream()
                        .max(Comparator.comparing(Datapoint::timestamp))
                        .map(Datapoint::average)
                        .orElse(0.0);
                    cpuPerWorker[idx] = latest;
                    System.out.printf("[IM] CPU %s = %.1f%%%n",
                        worker.getInstanceId(), latest);
                } else {
                    // VM acabou de arrancar — sem dados ainda
                    cpuPerWorker[idx] = 0.0;
                    System.out.println("[IM] Sem dados CPU para " + worker.getInstanceId());
                }

            } catch (AwsServiceException e) {
                System.err.println("[IM] Erro CloudWatch: " + e.getMessage());
                cpuPerWorker[idx] = 0.0;
            }
        }

        return cpuPerWorker;
    }

    // Média de CPU do cluster (para o AS)
    public double getClusterAverageCpu() {
        double[] cpus = getClusterCpuUsage();

        if (cpus.length == 0) 
            return 0.0;

        double sum = 0;
        for (double c : cpus) 
            sum += c;

        return sum / cpus.length;
    }

    // Carga estimada imediata (sem CloudWatch) — para decisões rápidas
    public double getClusterAverageLoad() {
        List<WorkerInstance> workers = getAvailableWorkers();
        
        if (workers.isEmpty()) 
            return 0.0;

        return workers.stream()
            .mapToLong(WorkerInstance::getAccumulatedComplexity)
            .average()
            .orElse(0.0);
    }


    public void markDraining(String instanceId) {
        WorkerInstance worker = workers.get(instanceId);
        if (worker != null) {
            worker.setDraining(true);
            System.out.println("[IM] Worker " + instanceId + " marcado como draining.");
        }
    }

    public int getLambdaInvocationsPerMinute() {
        try {
            GetMetricStatisticsRequest request = GetMetricStatisticsRequest.builder()
                .namespace("AWS/Lambda")
                .metricName("Invocations")
                .dimensions(Dimension.builder()
                    .name("FunctionName")
                    .value(System.getenv("CNV_LAMBDA_NAME"))
                    .build())
                .startTime(Instant.now().minus(1, ChronoUnit.MINUTES))
                .endTime(Instant.now())
                .period(60)
                .statistics(Statistic.SUM)
                .build();

            GetMetricStatisticsResponse response = cloudWatch.getMetricStatistics(request);
            List<Datapoint> datapoints = response.datapoints();

            if (!datapoints.isEmpty()) {
                double invocations = datapoints.stream()
                    .max(Comparator.comparing(Datapoint::timestamp))
                    .map(Datapoint::sum)
                    .orElse(0.0);

                System.out.printf("[IM] Lambda invocations last minute: %.0f%n", invocations);
                return (int) invocations;

            } else {
                System.out.println("[IM] Sem dados de invocations para a Lambda.");
                return 0;
            }

        } catch (AwsServiceException e) {
            System.err.println("[IM] Erro CloudWatch ao obter invocations: " + e.getMessage());
            return 0;
        }
    }


    public boolean hasPendingLaunches() {
        return !pendingLaunches.isEmpty();
    }


    public List<WorkerInstance> getDrainingWorkers() {
        return workers.values().stream()
            .filter(WorkerInstance::isDraining)
            .collect(Collectors.toList());
    }

    public void incrementLambdas() {
        activeLambdas.incrementAndGet();
    }
    
    public void decrementLambdas() {
        activeLambdas.decrementAndGet();
    }
    
    public int getActiveLambdas() {
        return activeLambdas.get();
    }
    
}
