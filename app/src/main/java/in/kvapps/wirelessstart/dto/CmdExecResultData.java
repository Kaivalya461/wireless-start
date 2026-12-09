package in.kvapps.wirelessstart.dto;

import in.kvapps.wirelessstart.enums.AckStatus;

public class CmdExecResultData {
    private String executedCommand;
    private String result;
    private long timeTaken;
    private AckStatus ackStatus;

    // Default (no-args) constructor
    public CmdExecResultData() {
    }

    // All-args constructor
    public CmdExecResultData(String executedCommand, String result, long timeTaken, AckStatus ackStatus) {
        this.executedCommand = executedCommand;
        this.result = result;
        this.timeTaken = timeTaken;
        this.ackStatus = ackStatus;
    }

    // Getters and Setters
    public String getExecutedCommand() {
        return executedCommand;
    }

    public void setExecutedCommand(String executedCommand) {
        this.executedCommand = executedCommand;
    }

    public String getResult() {
        return result;
    }

    public void setResult(String result) {
        this.result = result;
    }

    public long getTimeTaken() {
        return timeTaken;
    }

    public void setTimeTaken(long timeTaken) {
        this.timeTaken = timeTaken;
    }

    public AckStatus getAckStatus() {
        return ackStatus;
    }

    // toString method
    @Override
    public String toString() {
        return "CmdExecResultData{" +
                "executedCommand='" + executedCommand + '\'' +
                ", result='" + result + '\'' +
                ", timeTaken=" + timeTaken +
                ", ackStatus=" + ackStatus +
                '}';
    }
}