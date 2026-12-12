package com.object0r.monitor.tools.base;

import com.object0r.monitor.tools.Manager;
import com.object0r.monitor.tools.datatypes.HistoricValue;
import com.object0r.monitor.tools.datatypes.SshConnectionData;
import com.object0r.monitor.tools.datatypes.TimeInterval;
import com.object0r.monitor.tools.helpers.HistoricValuesManager;
import com.object0r.monitor.tools.helpers.PersistentFailureSignal;
import com.object0r.toortools.ConsoleColors;
import com.object0r.toortools.helpers.DateHelper;
import com.object0r.toortools.os.OsCommandOutput;
import com.object0r.toortools.os.OsHelper;

import java.io.UncheckedIOException;
import java.time.LocalDate;

import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.TimeUnit;

public abstract class BaseTest extends Thread
{
    private volatile boolean hasStarted = false;
    private volatile boolean hasCompleted = false;
    private boolean shouldRun = false;
    private boolean forceRun = false;
    private volatile long startedAtMillis = 0;
    private volatile long completedAtMillis = 0;
    private volatile String runningThreadName = "";
    private final Vector<RunningSection> runningSections = new Vector<RunningSection>();
    private String testReportPrefix = "osm - ";
    //protected abstract TimeInterval getRunEvery();

    protected boolean sendAggregated = false;

    protected TimeInterval getRunEvery()
    {
        return new TimeInterval(1, TimeUnit.HOURS);
    }

    protected TimeInterval getReportEvery()
    {
        return new TimeInterval(1, TimeUnit.SECONDS);
    }

    static ArrayList<String> pausedTests = new ArrayList<>();

    public BaseTest(BaseReporter reporters, boolean forceRun)
    {
        this(reporters);
        this.forceRun = forceRun;
    }

    public BaseTest(BaseReporter reporter)
    {
        reporters.add(reporter);
    }

    private Vector<BaseReporter> reporters = new Vector<BaseReporter>();

    public Vector<String> errors = new Vector<String>();


    public abstract String getTestName();

    public void run()
    {
        startedAtMillis = System.currentTimeMillis();
        hasStarted = true;
        String originalThreadName = Thread.currentThread().getName();
        runningThreadName = getTestName();
        Thread.currentThread().setName(runningThreadName);
        try
        {
            if (isTestPaused())
            {
                markCompleted();
                BaseTest.addTestToPaused(getTestName());
                return;
            }

            if (isTestPausedUntil())
            {
                markCompleted();
                BaseTest.addTestToPaused(getTestName() + " - " + getPausedUntilDate().toString());
                return;
            }

            if (isTestPausedUntil())
            {
                markCompleted();
                BaseTest.addTestToPaused(getTestName());
                return;
            }

            if (!shouldRun() && !forceRun)
            {
                markCompleted();
                return;
            }
            shouldRun = true;

            System.out.println("Running " + getTestName() + " (every " + getRunEvery().getCount() + " " + getRunEvery().getTimeUnit() + ")");
            //errors = runTests();
            errors = baseRunTests();
            if (errors.size() > 0)
            {
                ConsoleColors.printRed("Sending errors:");
            }
            boolean shouldReport = shouldReport();
            if (shouldReport)
            {
                //clean duplicates
                Set<String> set = new HashSet<String>();
                set.addAll(errors);
                errors.clear();
                errors.addAll(set);
                String separator = "\n----------------------\n";
                StringBuffer aggregatedErrors = new StringBuffer("");
                TimeInterval runEvery = getRunEvery();
                TimeInterval reportEvery = getReportEvery();
                String reportIntervalLine = reportEvery.getTimeUnit().toNanos(reportEvery.getCount()) > runEvery.getTimeUnit().toNanos(runEvery.getCount())
                        ? "\nReports Every: " + reportEvery : "";
                for (String error : errors)
                {
                    System.out.println(error);
                    for (BaseReporter reporter : reporters)
                    {
                        aggregatedErrors.append(error);
                        aggregatedErrors.append(separator);
                        if (!sendAggregated)
                        {
                            reporter.report(getTestReportPrefix() + getTestName(), error + "\nRuns Every: " + runEvery + reportIntervalLine);
                        }
                    }
                }
                if (sendAggregated && errors.size() > 0)
                {
                    for (BaseReporter reporter : reporters)
                    {
                        reporter.report(getTestReportPrefix() + getTestName() + " - " + errors.size() + " errors", aggregatedErrors.toString() + reportIntervalLine);
                    }
                }
            }
            markCompleted();
        }
        catch (UncheckedIOException failure)
        {
            // Scheduling and report keys are read outside baseRunTests.
            failure.printStackTrace();
            errors.add(getTestName() + " - " + failure.getMessage());
            for (BaseReporter reporter : reporters)
                reporter.report(getTestReportPrefix() + getTestName(), String.join("\n", errors));
            markCompleted();
        }
        finally
        {
            runningThreadName = "";
            Thread.currentThread().setName(originalThreadName);
        }
    }

    private void markCompleted()
    {
        completedAtMillis = System.currentTimeMillis();
        hasCompleted = true;
    }


    private static void addTestToPaused(String testName)
    {
        pausedTests.add(testName);
    }

    protected static ArrayList<String> getPausedTests()
    {
        return pausedTests;
    }


    private Vector<String> baseRunTests()
    {
        try
        {
            runTests();
        }
        catch (Exception e)
        {
            e.printStackTrace();
            exceptionToError(e);
        }
        return errors;
    }

    protected void exceptionToError(Exception e)
    {
        errors.add(getTestName() + " - Error happened while running test: " + e.toString());
    }


    private boolean shouldRun()
    {
        return should("_last_run", getRunEvery());
    }

    private boolean shouldReport()
    {
        return should("_last_report", getReportEvery());
    }


    private boolean should(String prefix, TimeInterval timeInterval)
    {
        String alwaysRun = Manager.getProperty(Manager.ALWAYS_RUN);
        if (alwaysRun != null && alwaysRun.equals("true"))
        {
            System.out.println("Should run returning true (Config Override).");
            return true;
        }

        String historicValueName = getScheduleKey() + prefix;

        HistoricValue historicValue = HistoricValuesManager.getSaved(historicValueName);
        if (historicValue == null)
        {
            //System.out.println("First time. Returning true");
            markRan(historicValueName);
            return true;
        }
        else
        {
            Date lastRunnedDate = historicValue.getTime();
            Date dateNow = new Date();

            long diff = DateHelper.getDateDiff(lastRunnedDate, dateNow, timeInterval.getTimeUnit());
            if (diff >= timeInterval.getCount())
            {
                //System.out.println("Diff is more than count. Returning true " + diff);
                markRan(historicValueName);
                return true;
            }
            else
            {
                //System.out.println("Diff is less than count. Returning false " + diff);
                return false;
            }
        }
    }

    protected String getScheduleKey()
    {
        return getClass().toString();
    }

    private void markRan(String historicValueName)
    {
        HistoricValue historicValue = new HistoricValue(historicValueName);
        HistoricValuesManager.saveValue(historicValue, historicValueName);
    }

    public BaseTest addReporter(BaseReporter reporter)
    {
        reporters.add(reporter);
        return this;
    }


    /**
     * Runs tests and returns a Vector with error messages.
     *
     * @return
     */
    protected abstract Vector<String> runTests() throws Exception;

    protected RunningSection trackRunningSection(String name)
    {
        RunningSection runningSection = new RunningSection(name);
        runningSections.add(runningSection);
        return runningSection;
    }

    public String getRunningSectionsStatus()
    {
        String status = "";
        synchronized (runningSections)
        {
            for (int i = 0; i < runningSections.size(); i++)
            {
                RunningSection runningSection = runningSections.get(i);
                status += runningSection.getName() + " - running for " + formatDuration(System.currentTimeMillis() - runningSection.getStartedAtMillis()) + "\n";
            }
        }
        return status;
    }

    protected class RunningSection implements AutoCloseable
    {
        private final String name;
        private final long startedAtMillis;
        private boolean closed = false;

        private RunningSection(String name)
        {
            if (name == null || name.trim().length() == 0)
            {
                name = "unnamed section";
            }
            this.name = name;
            this.startedAtMillis = System.currentTimeMillis();
        }

        private String getName()
        {
            return name;
        }

        private long getStartedAtMillis()
        {
            return startedAtMillis;
        }

        public void close()
        {
            if (!closed)
            {
                runningSections.remove(this);
                closed = true;
            }
        }
    }

    protected boolean checkIfValueHasChanged(String variableName, String valueString, int timeUnitValue, TimeUnit timeUnit)
    {
        return checkIfValueHasChanged(variableName, valueString, timeUnitValue, timeUnit, false);
    }

    protected HistoricValue getStoredValue(String variableName)
    {
        return HistoricValuesManager.getSaved(variableName);
    }

    /**
     * Returns true if value has changed, false if not.
     *
     * @param variableName  - A variable name
     * @param valueString   - The actual value of the variable
     * @param timeUnitValue - How many timeUnits (24)
     * @param timeUnit      - TimeUnit (TimeUnit.HOURS, TimeUnit.MINUTES etc)
     * @param numeric       - Check if value has increased as numeric.
     * @return boolean - true if value has changed, false otherwise.
     */
    protected boolean checkIfValueHasChanged(String variableName, String valueString, int timeUnitValue, TimeUnit timeUnit, boolean numeric)
    {
        return checkIfValueHasChanged(variableName, valueString, timeUnitValue, timeUnit, numeric, 0, null);
    }

    protected boolean checkIfValueHasChanged(String key, String value, int limit, TimeUnit unit, boolean numeric, int version)
    {
        return checkIfValueHasChanged(key, value, limit, unit, numeric, version, null);
    }

    /** Only an increased version starts a new window. Zero preserves existing timers. */
    protected boolean checkIfValueHasChanged(String key, String value, int limit, TimeUnit unit, boolean numeric,
                                            int version, String reason)
    {
        try
        {
            return HistoricValuesManager.check(key, value, limit, unit, numeric, version, reason);
        }
        catch (Exception failure)
        {
            failure.printStackTrace();
            errors.add(getTestName() + " - Cannot check historic value for " + key + ": " + failure.getMessage());
            return false;
        }
    }

    protected boolean checkIfNumericValueHasIncreased(String variableName, String subtitlesCountString, int timeUnitValue, TimeUnit timeUnit)
    {
        return checkIfValueHasChanged(variableName, subtitlesCountString, timeUnitValue, timeUnit, true);
    }

    protected boolean checkIfNumericValueHasIncreased(String key, String value, int limit, TimeUnit unit, int version)
    {
        return checkIfNumericValueHasIncreased(key, value, limit, unit, version, null);
    }

    protected boolean checkIfNumericValueHasIncreased(String key, String value, int limit, TimeUnit unit, int version, String reason)
    {
        return checkIfValueHasChanged(key, value, limit, unit, true, version, reason);
    }

    protected HistoricValue getLastObservedValue(String key) throws Exception
    {
        return HistoricValuesManager.getLastObservedValue(key);
    }

    protected String getCheckpointReport(String key, String current)
    {
        try
        {
            return HistoricValuesManager.getCheckpointReport(key, current);
        }
        catch (Exception failure)
        {
            failure.printStackTrace();
            return "Checkpoint details unavailable for " + key;
        }
    }

    /**
     * Returns true only after a failure has remained active for the requested time.
     * A successful check resets the failure start time.
     */
    protected boolean checkIfFailurePersists(String variableName, boolean failed, int timeUnitValue, TimeUnit timeUnit)
    {
        String configError = getPersistentFailureConfigError(variableName, timeUnitValue, timeUnit);
        if (configError != null)
        {
            errors.add(configError);
            return true;
        }

        return PersistentFailureSignal.updateAndCheck(
                getPersistentFailureVariableName(variableName),
                failed,
                timeUnitValue,
                timeUnit);
    }

    /**
     * Filters current errors through persistent-failure state. Empty errors reset
     * the timer. Non-empty errors are returned only after the same failure key
     * has remained failed for the requested time.
     */
    protected Vector<String> getErrorsIfFailurePersists(String variableName, Vector<String> currentErrors, int timeUnitValue, TimeUnit timeUnit)
    {
        Vector<String> persistentErrors = new Vector<String>();
        String configError = getPersistentFailureConfigError(variableName, timeUnitValue, timeUnit);
        if (configError != null)
        {
            persistentErrors.add(configError);
            return persistentErrors;
        }
        if (currentErrors == null)
        {
            persistentErrors.add(getTestName() + " - persistent failure currentErrors is null for " + variableName);
            return persistentErrors;
        }

        if (currentErrors.isEmpty())
        {
            checkIfFailurePersists(variableName, false, timeUnitValue, timeUnit);
            return persistentErrors;
        }

        if (checkIfFailurePersists(variableName, true, timeUnitValue, timeUnit))
        {
            persistentErrors.addAll(currentErrors);
        }
        return persistentErrors;
    }

    private String getPersistentFailureVariableName(String variableName)
    {
        return getClass().getName() + "." + variableName + ".persistentFailure";
    }

    private String getPersistentFailureConfigError(String variableName, int timeUnitValue, TimeUnit timeUnit)
    {
        if (variableName == null || variableName.trim().isEmpty())
        {
            return getTestName() + " - persistent failure variableName is empty";
        }
        if (timeUnitValue < 0)
        {
            return getTestName() + " - persistent failure timeUnitValue is invalid for " + variableName + ": " + timeUnitValue;
        }
        if (timeUnit == null)
        {
            return getTestName() + " - persistent failure timeUnit is null for " + variableName;
        }
        return null;
    }

    protected void triggerErrorIfVariableHasntChanged(String value, String valueName, int idleHours, TimeUnit timeUnit)
    {
        try
        {
            Integer.parseInt(value);
            if (!checkIfNumericValueHasIncreased(valueName, value, idleHours, timeUnit))
            {
                errors.add(valueName + " variable hasn't change in at least " + idleHours + " hours.");
            }
        }
        catch (Exception e)
        {
            errors.add(valueName + " is not an integer.");
            e.printStackTrace();
        }
    }

    protected void triggerErrorIfVariableHasntChanged(String value, String valueName, int idleHours)
    {
        triggerErrorIfVariableHasntChanged(value, valueName, idleHours, TimeUnit.HOURS);
    }

    protected Vector<String> getDirectoryContents(SshConnectionData sshConnectionData, String dir) throws Exception
    {
        Vector<String> files = new Vector<String>();
        String command = "find " + dir;
        OsCommandOutput osCommandOutput = OsHelper.runRemoteCommand(sshConnectionData.getHost(), sshConnectionData.getPort(), command, sshConnectionData.getUser(), sshConnectionData.getDirectory(), sshConnectionData.getPrivateKey());
        if (osCommandOutput.getExitCode() != 0)
        {
            errors.add("getDirectoryContents error: " + command + ": " + osCommandOutput.getErrorOutput());
            return files;
        }
        else
        {
            String commandResult = osCommandOutput.getStandardOutput();
            Scanner sc = new Scanner(commandResult);
            while (sc.hasNext())
            {
                files.add(sc.nextLine());
            }
        }
        return files;
    }

    private String getTestReportPrefix()
    {
        return testReportPrefix;
    }

    protected void setTestReportPrefix(String prefix)
    {
        testReportPrefix = prefix;
    }

    public boolean isSendAggregated()
    {
        return sendAggregated;
    }

    public void setSendAggregated(boolean sendAggregated)
    {
        this.sendAggregated = sendAggregated;
    }

    public boolean isTestPaused()
    {
        return false;
    }

    public boolean hasStarted()
    {
        return hasStarted;
    }

    public boolean hasCompleted()
    {
        return hasCompleted;
    }

    public String getRuntimeStatusLine()
    {
        String status = getTestName();
        if (!hasStarted())
        {
            return status + " - not started";
        }
        if (hasCompleted())
        {
            return status + " - completed in " + formatDuration(completedAtMillis - startedAtMillis);
        }

        status += " - running for " + formatDuration(System.currentTimeMillis() - startedAtMillis);
        if (runningThreadName != null && runningThreadName.length() > 0)
        {
            status += ", thread=" + runningThreadName;
        }
        return status;
    }

    public String getFullRuntimeStatus()
    {
        String status = getRuntimeStatusLine();
        String runningSectionsStatus = getRunningSectionsStatus();
        if (runningSectionsStatus.length() > 0)
        {
            status += "\nStill running:\n" + runningSectionsStatus;
        }
        return status;
    }

    private String formatDuration(long millis)
    {
        if (millis < 0)
        {
            millis = 0;
        }
        long seconds = millis / 1000;
        if (seconds < 60)
        {
            return seconds + " seconds";
        }
        long minutes = seconds / 60;
        if (minutes < 60)
        {
            return minutes + " minutes " + (seconds % 60) + " seconds";
        }
        return (minutes / 60) + " hours " + (minutes % 60) + " minutes";
    }

    public boolean isShouldRun()
    {
        return shouldRun;
    }


    // Method to get the pausedUntilDate
    public LocalDate getPausedUntilDate()
    {
        //return LocalDate.of(2021, 4, 23);
        return null;
    }

    // Method to check if the test is paused until a certain date
    public boolean isTestPausedUntil()
    {
        LocalDate pausedUntilDate = this.getPausedUntilDate();
        // If pausedUntilDate is null, return false
        if (pausedUntilDate == null)
        {
            return false;
        }

        // Get today's date
        LocalDate today = LocalDate.now();

        // If pausedUntilDate is the same or earlier than today, return false
        // If pausedUntilDate is later than today, return true
        return today.isBefore(pausedUntilDate);
    }

    public long errorAddAfter(int year, int month, int day, String error) {
        if (year <= 2022 || month < 1 || month > 12 || day < 1 || day > 31) {
            errors.add("Invalid date for delayed error: " + year + "-" + month + "-" + day + " " + error);
            return 0;
        }
        LocalDate currentDate = LocalDate.now();
        LocalDate specifiedDate = LocalDate.of(year, month, day);
        long daysBetween = ChronoUnit.DAYS.between(currentDate, specifiedDate);
        if (daysBetween < 0) {
            errors.add(error);
        }
        return daysBetween;
    }
}
