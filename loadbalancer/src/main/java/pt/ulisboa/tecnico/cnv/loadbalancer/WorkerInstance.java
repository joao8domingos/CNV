package pt.ulisboa.tecnico.cnv.loadbalancer;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public class WorkerInstance {

    private final String instanceId;
    private final String ip;
    private final int port;
    private volatile boolean draining = false;
    private volatile boolean cancelDrain = false;

    private final AtomicLong accumulatedComplexity = new AtomicLong(0);
    private final AtomicLong activeRequests = new AtomicLong(0);

    private volatile double cpuPercent = 0.0;
    private volatile long timestampCpuReading = 0L;

    public WorkerInstance(String instanceId, String ip, int port) {
        this.instanceId = instanceId;
        this.ip = ip;
        this.port = port;
    }

    public String getInstanceId() {
        return instanceId;
    }

    public String getIp() {
        return ip;
    }

    public int getPort() {
        return port;
    }

    public String getAdress() {
        return "http://" + ip + ":" + port;
    }

    public void addRequest(long complexity) {
        accumulatedComplexity.addAndGet(complexity);
        activeRequests.incrementAndGet();
    }

    public synchronized void completeRequest(long complexity) {
        accumulatedComplexity.addAndGet(-complexity);
        activeRequests.decrementAndGet();
        notifyAll(); // acordar a thread de drain
    }

    public long getAccumulatedComplexity() {
        return accumulatedComplexity.get();
    }

    public long getActiveRequests() {
        return activeRequests.get();
    }

    public boolean isDraining() { 
        return draining; 
    }

    public synchronized void cancelDrain() {
        this.cancelDrain = true;
        this.draining = false;
        notifyAll(); // acordar a thread de drain
    }
    
    public boolean isDrainCancelled() {
        return cancelDrain;
    }
    
    public void setDraining(boolean d) {
        this.draining = d;

        if (d) 
            this.cancelDrain = false; // reset ao iniciar drain
    }

    public double getCpuPercent() { 
        return cpuPercent; 
    }

    public long getTimestampCpuReading() { 
        return timestampCpuReading; 
    }

    public void updateCpu(double cpu) {
        this.cpuPercent = cpu;
        this.timestampCpuReading = System.currentTimeMillis();
    }

    public synchronized void waitUntilIdleOrCancelled() throws InterruptedException {
        while (getActiveRequests() > 0 && !cancelDrain) {
            wait(); // adormece até ser notificada
        }
    }
    
}
