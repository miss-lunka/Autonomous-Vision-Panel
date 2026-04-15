package kz.diploma.robot.service;

public class CommandService {
    public String handleCommand(String command) {
        if (command == null || command.isBlank()) {
            return "Команда бос";
        }

        String normalizedCommand = command.trim().toLowerCase();
        if (!normalizedCommand.equals("start") && !normalizedCommand.equals("stop")) {
            return "Белгісіз команда: " + command;
        }

        System.out.println("Robot command received: " + normalizedCommand);
        return "Команда қабылданды: " + normalizedCommand;
    }
}
