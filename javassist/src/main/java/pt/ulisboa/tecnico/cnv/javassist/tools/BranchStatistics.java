package pt.ulisboa.tecnico.cnv.javassist.tools;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javassist.CannotCompileException;
import javassist.CtBehavior;

public class BranchStatistics extends AbstractJavassistTool {

    /**
     * Maps method long names to a map of basic block positions to the number of executions.
     */
    //private static Map<String, Map<Integer, Integer>> counters = new HashMap<>();
    // threadId -> methodLongName -> blockPosition -> count
    //private static final Map<Long, Map<String, Map<Integer, Integer>>> threadCounters = new ConcurrentHashMap<>();
    private static final Map<Long, Map<String, int[]>> threadCounters = new ConcurrentHashMap<>();

    public BranchStatistics(List<String> packageNameList, String writeDestination) {
        super(packageNameList,writeDestination);
    }

    public static void visitBasicBlock(String methodLongName, int position) {
        long tid = Thread.currentThread().getId();

        /* 
        threadCounters
            .computeIfAbsent(tid, k -> new ConcurrentHashMap<>())
            .computeIfAbsent(methodLongName, k -> new ConcurrentHashMap<>())
            .merge(position, 1, Integer::sum);
        */

        Map<String, int[]> methodMap = threadCounters.computeIfAbsent(tid, k -> new HashMap<>());
        int[] blockMap = methodMap.computeIfAbsent(methodLongName, k -> new int[1000]);

        if (position < blockMap.length) {
            blockMap[position]++;
        }
    }

    public static void reset() {
        //threadCounters.put(Thread.currentThread().getId(), new ConcurrentHashMap<>());
        threadCounters.put(Thread.currentThread().getId(), new HashMap<>());
    }

    public static Map<String, int[]> getAndReset() {
        long tid = Thread.currentThread().getId();

        //Map<String, Map<Integer, Integer>> result =threadCounters.getOrDefault(tid, new ConcurrentHashMap<>());
        //threadCounters.put(tid, new ConcurrentHashMap<>());
        Map<String, int[]> result = threadCounters.getOrDefault(tid, new HashMap<>());
        threadCounters.put(tid, new HashMap<>());

        return result;
    }


    public static void printStats(Map<String, int[]> stats) {

        for (Map.Entry<String, int[]> method : stats.entrySet()) {

            System.out.println("[BranchStatistics] " + method.getKey());
            int[] blocks = method.getValue();

            for (int i = 0; i < blocks.length; i++) {
                if (blocks[i] > 0) { // Só imprime blocos que foram executados
                    System.out.printf("  block@%d -> %d execuções%n", i, blocks[i]);
                }
            }
        }
    }

    @Override
    protected void transform(CtBehavior behavior) throws Exception {
        String className  = behavior.getDeclaringClass().getSimpleName();
        String methodName = behavior.getName();

        boolean isGrayScott = className.equals("GrayScott") && methodName.equals("generate");
        boolean isDna = className.equals("Dna");

        if (isGrayScott || isDna) {
            super.transform(behavior); // injeta contadores só nestes métodos/classes
        }
    }

    @Override
    protected void transform(BasicBlock block) throws CannotCompileException {
        super.transform(block);
        block.behavior.insertAt(block.line, String.format(
            "%s.visitBasicBlock(\"%s\", %s);",
            BranchStatistics.class.getName(),
            block.getBehavior().getLongName(),
            block.getPosition()
        ));
    }
}