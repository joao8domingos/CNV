package pt.ulisboa.tecnico.cnv.javassist.tools;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javassist.CannotCompileException;
import javassist.CtBehavior;
import javassist.bytecode.CodeIterator;
import javassist.bytecode.Opcode;

public class ICountAWS extends CodeDumper {

    // [nblocks, nmethods, ninsts, nreads, nwrites, nbranches]
    private static final Map<Long, long[]> threadStats = new ConcurrentHashMap<>();

    private static long[] getStats() {
        return threadStats.computeIfAbsent(Thread.currentThread().getId(), k -> new long[6]);
    }

    public ICountAWS(List<String> packageNameList, String writeDestination) {
        super(packageNameList, writeDestination);
    }

    public static void incBasicBlock(int position, int length, int reads, int writes, int branches) {
        long[] s = getStats();
        s[0]++;           // nblocks
        s[2] += length;   // ninsts
        s[3] += reads;    // nreads
        s[4] += writes;   // nwrites
        s[5] += branches; // nbranches
    }

    public static void incBehavior(String name) {
        getStats()[1]++; // nmethods
    }

    public static void reset() {
        threadStats.put(Thread.currentThread().getId(), new long[6]);
    }

    public static long[] getAndReset() {
        long tid = Thread.currentThread().getId();
        long[] stats = threadStats.getOrDefault(tid, new long[6]);

        threadStats.put(tid, new long[6]);

        return stats;
        // [0]=nblocks [1]=nmethods [2]=ninsts [3]=nreads [4]=nwrites [5]=nbranches
    }

    public static void printStatistics() {
        long[] s = getStats();
        System.out.printf("[ICount] blocks=%d methods=%d insts=%d reads=%d writes=%d branches=%d%n", s[0], s[1], s[2], s[3], s[4], s[5]);
    }

    @Override
    protected void transform(CtBehavior behavior) throws Exception {
        super.transform(behavior);
        behavior.insertAfter(String.format("%s.incBehavior(\"%s\");",ICountAWS.class.getName(), behavior.getLongName()));

        if (behavior.getName().equals("main")) {
            behavior.insertAfter(String.format("%s.printStatistics();", ICountAWS.class.getName()));
        }
    }

    @Override
    protected void transform(BasicBlock block) throws CannotCompileException {
        super.transform(block);

        String className = block.behavior.getDeclaringClass().getSimpleName();

        int reads = 0, writes = 0, branches = 0;

        try {
            CodeIterator ci = block.behavior.getMethodInfo().getCodeAttribute().iterator();
            ci.move(block.getPosition());
            int end = block.getPosition() + block.getLength();

            while (ci.hasNext() && ci.lookAhead() < end) {
                int index = ci.next();
                int op    = ci.byteAt(index);

                if (className.equals("JuliaFractal")) {
                    switch (op) {
                        // branches
                        case Opcode.IFEQ: case Opcode.IFNE:
                        case Opcode.IFLT: case Opcode.IFGE:
                        case Opcode.IFGT: case Opcode.IFLE:
                        case Opcode.IF_ICMPEQ: case Opcode.IF_ICMPNE:
                        case Opcode.IF_ICMPLT: case Opcode.IF_ICMPGE:
                        case Opcode.IF_ICMPGT: case Opcode.IF_ICMPLE:
                        case Opcode.GOTO:
                            branches++; break;
                    }

                }
                else if (className.equals("GrayScott") ) { 
                    switch (op) {
                        // leituras de array
                        case Opcode.IALOAD: case Opcode.DALOAD:
                        case Opcode.FALOAD: case Opcode.LALOAD:
                        case Opcode.AALOAD: case Opcode.BALOAD:
                        case Opcode.CALOAD: case Opcode.SALOAD:
                            reads++; break;

    
                        // branches
                        case Opcode.IFEQ: case Opcode.IFNE:
                        case Opcode.IFLT: case Opcode.IFGE:
                        case Opcode.IFGT: case Opcode.IFLE:
                        case Opcode.IF_ICMPEQ: case Opcode.IF_ICMPNE:
                        case Opcode.IF_ICMPLT: case Opcode.IF_ICMPGE:
                        case Opcode.IF_ICMPGT: case Opcode.IF_ICMPLE:
                        case Opcode.GOTO:
                            branches++; break;
                    }
                }
                else {    
                    switch (op) {
                        // leituras de array
                        case Opcode.IALOAD: case Opcode.DALOAD:
                        case Opcode.FALOAD: case Opcode.LALOAD:
                        case Opcode.AALOAD: case Opcode.BALOAD:
                        case Opcode.CALOAD: case Opcode.SALOAD:
                            reads++; break;

                        // escritas em array
                        case Opcode.IASTORE: case Opcode.DASTORE:
                        case Opcode.FASTORE: case Opcode.LASTORE:
                        case Opcode.AASTORE: case Opcode.BASTORE:
                        case Opcode.CASTORE: case Opcode.SASTORE:
                            writes++; break;

                        // branches
                        case Opcode.IFEQ: case Opcode.IFNE:
                        case Opcode.IFLT: case Opcode.IFGE:
                        case Opcode.IFGT: case Opcode.IFLE:
                        case Opcode.IF_ICMPEQ: case Opcode.IF_ICMPNE:
                        case Opcode.IF_ICMPLT: case Opcode.IF_ICMPGE:
                        case Opcode.IF_ICMPGT: case Opcode.IF_ICMPLE:
                        case Opcode.GOTO:
                            branches++; break;
                    }
                }
            }
        } catch (Exception e) {
            // continua sem as métricas extra se falhar
        }

        // valores calculados em compile-time -> zero overhead extra em runtime
        block.behavior.insertAt(block.line, String.format(
            "%s.incBasicBlock(%s, %s, %s, %s, %s);",
            ICountAWS.class.getName(), block.getPosition(), block.getLength(), reads, writes, branches));
    }
}
