package pt.ulisboa.tecnico.cnv.loadbalancer;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.concurrent.Executors;
import pt.ulisboa.tecnico.cnv.javassist.MetricsRepository;


public class LoadBalancer {

    private static final int PORT = 8000;

    public static void main(String[] args) throws Exception {
        
        InstanceManager instanceManager = new InstanceManager();
        instanceManager.start();

        // Em LoadBalancer.java, logo após instanceManager.start(), adicionar:

        // Popular tabelas de cache com dados históricos 
        MetricsRepository.initCacheIfEmpty("CNV-Metrics-Fractals",  "/cache/dynamo_fractals.csv");
        MetricsRepository.initCacheIfEmpty("CNV-Metrics-GrayScott", "/cache/dynamo_grayscott.csv");
        MetricsRepository.initCacheIfEmpty("CNV-Metrics-DNA",       "/cache/dynamo_dna.csv");

        if (instanceManager.getAvailableWorkers().isEmpty()) {
            System.out.println("[LB] Sem workers ao arrancar — a lançar VM inicial...");
            instanceManager.launchInstance();
        }

        ModelRetrainer modelRetrainer = new ModelRetrainer();
        modelRetrainer.init();
        modelRetrainer.start();

        
        AutoScaler autoScaler = new AutoScaler(instanceManager);
        new Thread(autoScaler).start();

        // Iniciar o WebServer do LB
        HttpServer server = HttpServer.create(new InetSocketAddress(PORT), 0);
        server.setExecutor(Executors.newCachedThreadPool());

        // Handler para cada workload — encaminha para VMs
        //RequestForwarder forwarder = new RequestForwarder(instanceManager);
        RequestForwarder forwarder = new RequestForwarder(instanceManager, modelRetrainer);
        
        server.createContext("/fractals",   forwarder);
        server.createContext("/grayscott",  forwarder);
        server.createContext("/dna",        forwarder);

        server.start();
        System.out.println("[LB] Load Balancer a correr na porta " + PORT);
    }
}
