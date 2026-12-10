package common;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.Map;

/**
 * Remote interface of the Score Service (Java RMI).
 * It lives in "common" because both the server (score) and clients (solver) need it.
 */
public interface ScoreService extends Remote {

    /** Checks the answer against the stored correct answer and adds points if it is correct. */
    SubmitResult submitAnswer(String taskId, String playerName, String answer) throws RemoteException;

    /** Player name -> score, sorted from best to worst. */
    Map<String, Integer> getScoreboard() throws RemoteException;

    /** Score of one player (0 if unknown). */
    int getPlayerScore(String playerName) throws RemoteException;
}
