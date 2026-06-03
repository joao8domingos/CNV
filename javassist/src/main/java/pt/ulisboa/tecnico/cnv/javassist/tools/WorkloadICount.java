package pt.ulisboa.tecnico.cnv.javassist.tools;

import java.util.List;
import javassist.CtBehavior;

public class WorkloadICount extends ICountAWS {

    public WorkloadICount(List<String> packageNameList, String writeDestination) {
        super(packageNameList, writeDestination);
    }

    @Override
    protected void transform(CtBehavior behavior) throws Exception {
        String className = behavior.getDeclaringClass().getSimpleName();
        String methodName = behavior.getName();

        
        boolean isWorkload =
            (className.equals("JuliaFractal") && methodName.equals("generate")) ||
            (className.equals("GrayScott") && methodName.equals("generate")) ||
            (className.equals("Dna"));

        if (isWorkload) {
            super.transform(behavior); // injeta contadores só nestes métodos
        }
        
    }
}