import java.util.Scanner;
import java.util.Set;
import java.util.HashSet;
import java.util.Arrays;
import java.util.List;
import java.util.ArrayList;
import java.io.File;
import java.io.PrintStream;
import java.io.FileOutputStream;

public class Main {
    private static final Set<String> BUILTINS = new HashSet<>(Arrays.asList("exit", "echo", "type", "pwd", "cd"));
    private static String currentDirectory = System.getProperty("user.dir");

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        while (true) {
            System.out.print("$ ");
            if (!scanner.hasNextLine()) {
                break;
            }
            String input = scanner.nextLine();
            List<String> list = parseCommandLine(input);
            if (list.isEmpty()) {
                continue;
            }
            
            String command = list.get(0);
            List<String> commandArgs = list.subList(1, list.size());
            
            // Parse redirection
            String redirectFile = null;
            List<String> actualArgs = new ArrayList<>(commandArgs);
            int redirectIdx = -1;
            for (int i = 0; i < commandArgs.size(); i++) {
                String arg = commandArgs.get(i);
                if (arg.equals(">") || arg.equals("1>")) {
                    redirectIdx = i;
                    break;
                }
            }
            if (redirectIdx != -1 && redirectIdx + 1 < commandArgs.size()) {
                redirectFile = commandArgs.get(redirectIdx + 1);
                actualArgs = new ArrayList<>(commandArgs.subList(0, redirectIdx));
            }
            
            PrintStream out = System.out;
            boolean isRedirected = (redirectFile != null);
            if (isRedirected) {
                File file;
                if (redirectFile.startsWith("/")) {
                    file = new File(redirectFile);
                } else if (redirectFile.startsWith("~")) {
                    String home = System.getenv("HOME");
                    if (home == null) {
                        home = System.getProperty("user.home");
                    }
                    file = new File(home + redirectFile.substring(1));
                } else {
                    file = new File(currentDirectory, redirectFile);
                }
                File parent = file.getParentFile();
                if (parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                out = new PrintStream(new FileOutputStream(file, false));
            }
            
            try {
                if (command.equals("exit")) {
                    System.exit(0);
                } else if (command.equals("echo")) {
                    out.println(String.join(" ", actualArgs));
                } else if (command.equals("pwd")) {
                    out.println(currentDirectory);
                } else if (command.equals("cd")) {
                    if (actualArgs.isEmpty()) {
                        continue;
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
                        System.err.println("cd: " + target + ": No such file or directory");
                    }
                } else if (command.equals("type")) {
                    if (actualArgs.isEmpty()) {
                        continue;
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
                } else {
                    File exe = getExecutable(command);
                    if (exe != null) {
                        List<String> cmd = new ArrayList<>();
                        cmd.add(command);
                        cmd.addAll(actualArgs);
                        ProcessBuilder pb = new ProcessBuilder(cmd);
                        pb.directory(new File(currentDirectory));
                        if (isRedirected) {
                            File file;
                            if (redirectFile.startsWith("/")) {
                                file = new File(redirectFile);
                            } else if (redirectFile.startsWith("~")) {
                                String home = System.getenv("HOME");
                                if (home == null) {
                                    home = System.getProperty("user.home");
                                }
                                file = new File(home + redirectFile.substring(1));
                            } else {
                                file = new File(currentDirectory, redirectFile);
                            }
                            pb.redirectOutput(file);
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        } else {
                            pb.inheritIO();
                        }
                        Process process = pb.start();
                        process.waitFor();
                    } else {
                        System.err.println(command + ": command not found");
                    }
                }
            } finally {
                if (isRedirected && out != null) {
                    out.close();
                }
            }
        }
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
}
