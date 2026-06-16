import java.util.Scanner;
import java.util.Set;
import java.util.HashSet;
import java.util.Arrays;

public class Main {
    private static final Set<String> BUILTINS = new HashSet<>(Arrays.asList("exit", "echo", "type"));

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        while (true) {
            System.out.print("$ ");
            if (!scanner.hasNextLine()) {
                break;
            }
            String input = scanner.nextLine().trim();
            if (input.isEmpty()) {
                continue;
            }
            
            // Parse command and arguments
            int firstSpaceIdx = input.indexOf(' ');
            String command = (firstSpaceIdx == -1) ? input : input.substring(0, firstSpaceIdx);
            String arguments = (firstSpaceIdx == -1) ? "" : input.substring(firstSpaceIdx + 1).trim();
            
            if (command.equals("exit")) {
                System.exit(0);
            } else if (command.equals("echo")) {
                System.out.println(arguments);
            } else if (command.equals("type")) {
                if (BUILTINS.contains(arguments)) {
                    System.out.println(arguments + " is a shell builtin");
                } else {
                    System.out.println(arguments + ": not found");
                }
            } else {
                System.out.println(command + ": command not found");
            }
        }
    }
}
