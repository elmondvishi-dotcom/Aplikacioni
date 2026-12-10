package common;

/**
 * Names used for routing. A message's "to" field can be an exact service name
 * (e.g. "Solver-alice") or a role (e.g. "SolverService" = every registered solver).
 */
public final class ServiceNames {

    public static final String COORDINATOR = "Coordinator";
    public static final String TASK_SERVICE = "TaskService";
    public static final String SOLVER_SERVICE = "SolverService";
    public static final String SCORE_SERVICE = "ScoreService";

    /** Name under which the Score Service is bound in the RMI registry. */
    public static final String RMI_BINDING = "ScoreService";

    /** Answer a solver sends when the time limit expires. */
    public static final String TIMEOUT_ANSWER = "TIMEOUT";

    private ServiceNames() { }
}
