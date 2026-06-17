import java.util.Scanner;
import java.util.Set;
import java.util.HashSet;
import java.util.Arrays;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import java.io.File;
import java.io.PrintStream;
import java.io.FileOutputStream;

public class Main {
    private static final Set<String> BUILTINS = new HashSet<>(Arrays.asList("exit", "echo", "type", "pwd", "cd", "jobs"));
    private static String currentDirectory = System.getProperty("user.dir");

    private static boolean isRawMode = false;

    private static class Job {
        int jobNum;
        long pid;
        String command;
        String status;
        Process process;

        Job(int jobNum, long pid, String command, String status, Process process) {
            this.jobNum = jobNum;
            this.pid = pid;
            this.command = command;
            this.status = status;
            this.process = process;
        }
    }
    private static final List<Job> JOBS = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            String cmdName = args[0];
            List<String> actualArgs = Arrays.asList(args).subList(1, args.length);
            if (BUILTINS.contains(cmdName)) {
                executeBuiltin(cmdName, actualArgs, System.out, System.err);
                System.exit(0);
            }
        }
        try {
            ProcessBuilder pb = new ProcessBuilder("stty", "-icanon", "-echo");
            pb.inheritIO();
            Process p = pb.start();
            int exitCode = p.waitFor();
            isRawMode = (exitCode == 0);
        } catch (Exception e) {
            isRawMode = false;
        }

        if (isRawMode) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                restoreTerminal();
            }));
        }

        Scanner scanner = new Scanner(System.in);
        int lastKey = -1;
        while (true) {
            printPrompt();
            String input;
            if (isRawMode) {
                StringBuilder buffer = new StringBuilder();
                while (true) {
                    int c = System.in.read();
                    if (c == -1) {
                        input = buffer.length() > 0 ? buffer.toString() : null;
                        break;
                    }
                    if (c == 3) { // Ctrl+C
                        System.out.print("^C\r\n");
                        System.out.flush();
                        printPrompt();
                        buffer.setLength(0);
                        lastKey = c;
                        continue;
                    }
                    if (c == 4) { // Ctrl+D
                        if (buffer.length() == 0) {
                            input = null;
                            break;
                        }
                        lastKey = c;
                        continue;
                    }
                    if (c == 10 || c == 13) { // Enter (\n or \r)
                        System.out.print("\r\n");
                        System.out.flush();
                        input = buffer.toString();
                        break;
                    }
                    if (c == 9) { // Tab
                        handleAutocomplete(buffer, lastKey == 9);
                        lastKey = c;
                        continue;
                    }
                    if (c == 127 || c == 8) { // Backspace
                        if (buffer.length() > 0) {
                            buffer.deleteCharAt(buffer.length() - 1);
                            System.out.print("\b \b");
                            System.out.flush();
                        }
                        lastKey = c;
                        continue;
                    }
                    buffer.append((char) c);
                    System.out.print((char) c);
                    System.out.flush();
                    lastKey = c;
                }
            } else {
                if (!scanner.hasNextLine()) {
                    break;
                }
                input = scanner.nextLine();
            }

            if (input == null) {
                break;
            }
            List<String> list = parseCommandLine(input);
            if (list.isEmpty()) {
                continue;
            }
            
            boolean isBackground = false;
            if (list.get(list.size() - 1).equals("&")) {
                isBackground = true;
                list.remove(list.size() - 1);
            }
            if (list.isEmpty()) {
                continue;
            }
            
            int pipeIndex = list.indexOf("|");
            if (pipeIndex != -1) {
                List<List<String>> stages = new ArrayList<>();
                List<String> currentStage = new ArrayList<>();
                for (String token : list) {
                    if (token.equals("|")) {
                        stages.add(currentStage);
                        currentStage = new ArrayList<>();
                    } else {
                        currentStage.add(token);
                    }
                }
                stages.add(currentStage);
                
                List<ProcessBuilder> builders = new ArrayList<>();
                boolean ok = true;
                for (int i = 0; i < stages.size(); i++) {
                    List<String> stage = stages.get(i);
                    if (stage.isEmpty()) {
                        System.err.println("syntax error near unexpected token `|'");
                        ok = false;
                        break;
                    }
                    boolean isLast = (i == stages.size() - 1);
                    ProcessBuilder pb = createProcessBuilderForStage(stage, isLast);
                    if (pb == null) {
                        ok = false;
                        break;
                    }
                    builders.add(pb);
                }
                
                if (!ok) {
                    continue;
                }
                
                try {
                    List<Process> processes = ProcessBuilder.startPipeline(builders);
                    if (isBackground) {
                        int jobNum = allocateJobNumber();
                        Process lastProcess = processes.get(processes.size() - 1);
                        long pid = lastProcess.pid();
                        System.out.println("[" + jobNum + "] " + pid);
                        System.out.flush();
                        JOBS.add(new Job(jobNum, pid, input, "Running", lastProcess));
                    } else {
                        for (Process p : processes) {
                            p.waitFor();
                        }
                    }
                } catch (Exception e) {
                    System.err.println("Error executing pipeline: " + e.getMessage());
                }
                continue;
            }
            
            String command = list.get(0);
            List<String> commandArgs = list.subList(1, list.size());
            
            // Parse redirection
            String redirectStdoutFile = null;
            String redirectStderrFile = null;
            boolean appendStdout = false;
            boolean appendStderr = false;
            List<String> actualArgs = new ArrayList<>();
            
            for (int i = 0; i < commandArgs.size(); i++) {
                String arg = commandArgs.get(i);
                if (arg.equals(">") || arg.equals("1>")) {
                    if (i + 1 < commandArgs.size()) {
                        redirectStdoutFile = commandArgs.get(i + 1);
                        appendStdout = false;
                        i++; // skip filename
                    }
                } else if (arg.equals(">>") || arg.equals("1>>")) {
                    if (i + 1 < commandArgs.size()) {
                        redirectStdoutFile = commandArgs.get(i + 1);
                        appendStdout = true;
                        i++; // skip filename
                    }
                } else if (arg.equals("2>")) {
                    if (i + 1 < commandArgs.size()) {
                        redirectStderrFile = commandArgs.get(i + 1);
                        appendStderr = false;
                        i++; // skip filename
                    }
                } else if (arg.equals("2>>")) {
                    if (i + 1 < commandArgs.size()) {
                        redirectStderrFile = commandArgs.get(i + 1);
                        appendStderr = true;
                        i++; // skip filename
                    }
                } else {
                    actualArgs.add(arg);
                }
            }
            
            PrintStream out = System.out;
            PrintStream err = System.err;
            boolean isBuiltinCommand = BUILTINS.contains(command);
            boolean isOutRedirected = (redirectStdoutFile != null);
            boolean isErrRedirected = (redirectStderrFile != null);
            
            if (isOutRedirected && isBuiltinCommand) {
                File file = resolvePath(redirectStdoutFile);
                ensureParentExists(file);
                out = new PrintStream(new FileOutputStream(file, appendStdout));
            }
            if (isErrRedirected && isBuiltinCommand) {
                File file = resolvePath(redirectStderrFile);
                ensureParentExists(file);
                err = new PrintStream(new FileOutputStream(file, appendStderr));
            }
            
            try {
                if (isBuiltinCommand) {
                    executeBuiltin(command, actualArgs, out, err);
                } else {
                    File exe = getExecutable(command);
                    if (exe != null) {
                        List<String> cmd = new ArrayList<>();
                        cmd.add(command);
                        cmd.addAll(actualArgs);
                        ProcessBuilder pb = new ProcessBuilder(cmd);
                        pb.directory(new File(currentDirectory));
                        
                        if (isOutRedirected) {
                            File file = resolvePath(redirectStdoutFile);
                            ensureParentExists(file);
                            if (appendStdout) {
                                pb.redirectOutput(ProcessBuilder.Redirect.appendTo(file));
                            } else {
                                pb.redirectOutput(file);
                            }
                        } else {
                            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        }
                        
                        if (isErrRedirected) {
                            File file = resolvePath(redirectStderrFile);
                            ensureParentExists(file);
                            if (appendStderr) {
                                pb.redirectError(ProcessBuilder.Redirect.appendTo(file));
                            } else {
                                pb.redirectError(file);
                            }
                        } else {
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        }
                        
                        Process process = pb.start();
                        if (isBackground) {
                            int jobNum = allocateJobNumber();
                            long pid = process.pid();
                            System.out.println("[" + jobNum + "] " + pid);
                            System.out.flush();
                            JOBS.add(new Job(jobNum, pid, input, "Running", process));
                        } else {
                            process.waitFor();
                        }
                    } else {
                        err.println(command + ": command not found");
                    }
                }
            } finally {
                if (isOutRedirected && out != null && out != System.out) {
                    out.close();
                }
                if (isErrRedirected && err != null && err != System.err) {
                    err.close();
                }
            }
        }
        restoreTerminal();
    }

    private static List<String> parseCommandLine(String input) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean insideSingleQuotes = false;
        boolean insideDoubleQuotes = false;
        boolean argActive = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (insideSingleQuotes) {
                if (c == '\'') {
                    insideSingleQuotes = false;
                } else {
                    current.append(c);
                }
            } else if (insideDoubleQuotes) {
                if (c == '"') {
                    insideDoubleQuotes = false;
                } else if (c == '\\') {
                    if (i + 1 < input.length()) {
                        char next = input.charAt(i + 1);
                        if (next == '\\' || next == '"' || next == '$' || next == '`') {
                            current.append(next);
                            i++;
                        } else {
                            current.append(c);
                        }
                    } else {
                        current.append(c);
                    }
                } else {
                    current.append(c);
                }
            } else {
                if (c == '\'') {
                    insideSingleQuotes = true;
                    argActive = true;
                } else if (c == '"') {
                    insideDoubleQuotes = true;
                    argActive = true;
                } else if (c == '\\') {
                    if (i + 1 < input.length()) {
                        char next = input.charAt(i + 1);
                        current.append(next);
                        i++;
                        argActive = true;
                    } else {
                        current.append(c);
                        argActive = true;
                    }
                } else if (Character.isWhitespace(c)) {
                    if (argActive) {
                        args.add(current.toString());
                        current.setLength(0);
                        argActive = false;
                    }
                } else {
                    current.append(c);
                    argActive = true;
                }
            }
        }
        if (argActive) {
            args.add(current.toString());
        }
        return args;
    }

    private static File getExecutable(String command) {
        if (command.contains("/") || command.contains(File.separator)) {
            File file = new File(command);
            if (file.exists() && file.isFile() && file.canExecute()) {
                return file;
            }
            return null;
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) {
            return null;
        }
        String[] directories = pathEnv.split(File.pathSeparator);
        for (String directory : directories) {
            File file = new File(directory, command);
            if (file.exists() && file.isFile() && file.canExecute()) {
                return file;
            }
        }
        return null;
    }

    private static File resolvePath(String path) {
        if (path.startsWith("/")) {
            return new File(path);
        } else if (path.startsWith("~")) {
            String home = System.getenv("HOME");
            if (home == null) {
                home = System.getProperty("user.home");
            }
            return new File(home + path.substring(1));
        } else {
            return new File(currentDirectory, path);
        }
    }

    private static void ensureParentExists(File file) {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
    }

    private static void restoreTerminal() {
        try {
            ProcessBuilder pb = new ProcessBuilder("stty", "icanon", "echo");
            pb.inheritIO();
            pb.start().waitFor();
        } catch (Exception e) {}
    }

    private static void handleAutocomplete(StringBuilder buffer, boolean doubleTab) {
        String input = buffer.toString();
        if (input.contains(" ")) {
            return;
        }
        List<String> candidates = getCommandCandidates(input);
        if (candidates.isEmpty()) {
            System.out.print("\u0007");
            System.out.flush();
            return;
        }
        if (candidates.size() == 1) {
            String candidate = candidates.get(0);
            String suffix = candidate.substring(input.length()) + " ";
            buffer.append(suffix);
            System.out.print(suffix);
            System.out.flush();
        } else {
            String prefix = getLongestCommonPrefix(candidates);
            if (prefix.length() > input.length()) {
                String suffix = prefix.substring(input.length());
                buffer.append(suffix);
                System.out.print(suffix);
                System.out.flush();
            } else {
                if (doubleTab) {
                    System.out.print("\r\n");
                    System.out.println(String.join("  ", candidates));
                    System.out.print("$ " + buffer.toString());
                    System.out.flush();
                } else {
                    System.out.print("\u0007");
                    System.out.flush();
                }
            }
        }
    }

    private static List<String> getCommandCandidates(String input) {
        Set<String> uniqueCandidates = new HashSet<>();
        for (String builtin : BUILTINS) {
            if (builtin.startsWith(input)) {
                uniqueCandidates.add(builtin);
            }
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            String[] directories = pathEnv.split(File.pathSeparator);
            for (String directory : directories) {
                File dir = new File(directory);
                if (dir.exists() && dir.isDirectory()) {
                    File[] files = dir.listFiles();
                    if (files != null) {
                        for (File file : files) {
                            if (file.isFile() && file.canExecute() && file.getName().startsWith(input)) {
                                uniqueCandidates.add(file.getName());
                            }
                        }
                    }
                }
            }
        }
        List<String> sorted = new ArrayList<>(uniqueCandidates);
        java.util.Collections.sort(sorted);
        return sorted;
    }

    private static String getLongestCommonPrefix(List<String> strs) {
        if (strs == null || strs.isEmpty()) return "";
        String prefix = strs.get(0);
        for (int i = 1; i < strs.size(); i++) {
            while (strs.get(i).indexOf(prefix) != 0) {
                prefix = prefix.substring(0, prefix.length() - 1);
                if (prefix.isEmpty()) return "";
            }
        }
        return prefix;
    }

    private static int allocateJobNumber() {
        int num = 1;
        while (true) {
            boolean inUse = false;
            for (Job job : JOBS) {
                if (job.jobNum == num) {
                    inUse = true;
                    break;
                }
            }
            if (!inUse) {
                return num;
            }
            num++;
        }
    }

    private static void printPrompt() {
        reapAndDisplayDoneJobs(System.out);
        System.out.print("$ ");
        System.out.flush();
    }

    private static char getJobMarker(int jobNum, List<Job> jobs) {
        int maxJobNum = -1;
        int secondMaxJobNum = -1;
        for (Job job : jobs) {
            if (job.jobNum > maxJobNum) {
                secondMaxJobNum = maxJobNum;
                maxJobNum = job.jobNum;
            } else if (job.jobNum > secondMaxJobNum) {
                secondMaxJobNum = job.jobNum;
            }
        }
        if (jobNum == maxJobNum) {
            return '+';
        }
        if (jobNum == secondMaxJobNum) {
            return '-';
        }
        return ' ';
    }

    private static String formatJobCommand(Job job) {
        String cmd = job.command;
        if ("Done".equals(job.status)) {
            cmd = cmd.trim();
            if (cmd.endsWith("&")) {
                cmd = cmd.substring(0, cmd.length() - 1).trim();
            }
        }
        return cmd;
    }

    private static void checkJobCompletion() {
        for (Job job : JOBS) {
            if ("Running".equals(job.status) && job.process != null) {
                try {
                    if (job.process.waitFor(0, TimeUnit.MILLISECONDS)) {
                        job.status = "Done";
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private static void reapAndDisplayDoneJobs(PrintStream out) {
        checkJobCompletion();
        List<Job> doneJobs = new ArrayList<>();
        for (Job job : JOBS) {
            if ("Done".equals(job.status)) {
                doneJobs.add(job);
            }
        }
        for (Job job : doneJobs) {
            char marker = getJobMarker(job.jobNum, JOBS);
            out.printf("[%d]%c  %-24s%s\n", job.jobNum, marker, job.status, formatJobCommand(job));
        }
        if (!doneJobs.isEmpty()) {
            out.flush();
            JOBS.removeIf(job -> "Done".equals(job.status));
        }
    }

    private static void executeBuiltin(String command, List<String> actualArgs, PrintStream out, PrintStream err) {
        if (command.equals("exit")) {
            restoreTerminal();
            System.exit(0);
        } else if (command.equals("echo")) {
            out.println(String.join(" ", actualArgs));
        } else if (command.equals("pwd")) {
            out.println(currentDirectory);
        } else if (command.equals("jobs")) {
            checkJobCompletion();
            for (Job job : JOBS) {
                char marker = getJobMarker(job.jobNum, JOBS);
                out.printf("[%d]%c  %-24s%s\n", job.jobNum, marker, job.status, formatJobCommand(job));
            }
            out.flush();
            JOBS.removeIf(job -> "Done".equals(job.status));
        } else if (command.equals("cd")) {
            if (actualArgs.isEmpty()) {
                return;
            }
            String target = actualArgs.get(0);
            File dir;
            if (target.startsWith("/")) {
                dir = new File(target);
            } else if (target.startsWith("~")) {
                String home = System.getenv("HOME");
                if (home == null) {
                    home = System.getProperty("user.home");
                }
                dir = new File(home + target.substring(1));
            } else {
                dir = new File(currentDirectory, target);
            }
            
            if (dir.exists() && dir.isDirectory()) {
                try {
                    currentDirectory = dir.getCanonicalPath();
                } catch (Exception e) {
                    currentDirectory = dir.getAbsolutePath();
                }
            } else {
                err.println("cd: " + target + ": No such file or directory");
            }
        } else if (command.equals("type")) {
            if (actualArgs.isEmpty()) {
                return;
            }
            String target = actualArgs.get(0);
            if (BUILTINS.contains(target)) {
                out.println(target + " is a shell builtin");
            } else {
                File exe = getExecutable(target);
                if (exe != null) {
                    out.println(target + " is " + exe.getAbsolutePath());
                } else {
                    out.println(target + ": not found");
                }
            }
        }
    }

    private static ProcessBuilder createProcessBuilderForStage(List<String> stageTokens, boolean isLast) {
        if (stageTokens.isEmpty()) {
            return null;
        }
        String command = stageTokens.get(0);
        List<String> commandArgs = stageTokens.subList(1, stageTokens.size());
        
        String redirectStdoutFile = null;
        String redirectStderrFile = null;
        boolean appendStdout = false;
        boolean appendStderr = false;
        List<String> actualArgs = new ArrayList<>();
        
        for (int i = 0; i < commandArgs.size(); i++) {
            String arg = commandArgs.get(i);
            if (arg.equals(">") || arg.equals("1>")) {
                if (i + 1 < commandArgs.size()) {
                    redirectStdoutFile = commandArgs.get(i + 1);
                    appendStdout = false;
                    i++;
                }
            } else if (arg.equals(">>") || arg.equals("1>>")) {
                if (i + 1 < commandArgs.size()) {
                    redirectStdoutFile = commandArgs.get(i + 1);
                    appendStdout = true;
                    i++;
                }
            } else if (arg.equals("2>")) {
                if (i + 1 < commandArgs.size()) {
                    redirectStderrFile = commandArgs.get(i + 1);
                    appendStderr = false;
                    i++;
                }
            } else if (arg.equals("2>>")) {
                if (i + 1 < commandArgs.size()) {
                    redirectStderrFile = commandArgs.get(i + 1);
                    appendStderr = true;
                    i++;
                }
            } else {
                actualArgs.add(arg);
            }
        }
        
        ProcessBuilder pb;
        if (BUILTINS.contains(command)) {
            String javaBin = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
            String classpath = System.getProperty("java.class.path");
            List<String> cmd = new ArrayList<>();
            cmd.add(javaBin);
            cmd.add("--enable-preview");
            cmd.add("-cp");
            cmd.add(classpath);
            cmd.add("Main");
            cmd.add(command);
            cmd.addAll(actualArgs);
            pb = new ProcessBuilder(cmd);
        } else {
            File exe = getExecutable(command);
            if (exe == null) {
                System.err.println(command + ": command not found");
                return null;
            }
            List<String> cmd = new ArrayList<>();
            cmd.add(command);
            cmd.addAll(actualArgs);
            pb = new ProcessBuilder(cmd);
        }
        
        pb.directory(new File(currentDirectory));
        
        if (redirectStdoutFile != null) {
            File file = resolvePath(redirectStdoutFile);
            ensureParentExists(file);
            if (appendStdout) {
                pb.redirectOutput(ProcessBuilder.Redirect.appendTo(file));
            } else {
                pb.redirectOutput(file);
            }
        } else {
            if (isLast) {
                pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
            } else {
                pb.redirectOutput(ProcessBuilder.Redirect.PIPE);
            }
        }
        
        if (redirectStderrFile != null) {
            File file = resolvePath(redirectStderrFile);
            ensureParentExists(file);
            if (appendStderr) {
                pb.redirectError(ProcessBuilder.Redirect.appendTo(file));
            } else {
                pb.redirectError(file);
            }
        } else {
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
        }
        
        return pb;
    }
}
