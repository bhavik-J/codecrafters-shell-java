import java.util.Scanner;

public class Main {
    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        while (true) {
            System.out.print("$ ");
            if (!scanner.hasNextLine()) {
                break;
            }
            String input = scanner.nextLine();
            if (input.equals("exit") || input.startsWith("exit ")) {
                System.exit(0);
            } else if (input.equals("echo") || input.startsWith("echo ")) {
                if (input.equals("echo")) {
                    System.out.println();
                } else {
                    System.out.println(input.substring(5));
                }
            } else {
                System.out.println(input + ": command not found");
            }
        }
    }
}
