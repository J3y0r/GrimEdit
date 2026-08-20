package ac.grim.grimac.command.commands;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.command.BuildableCommand;
import ac.grim.grimac.command.CommandUtils;
import ac.grim.grimac.ml.RnnRecordingMode;
import ac.grim.grimac.ml.RnnService;
import ac.grim.grimac.ml.RnnTrainingResult;
import ac.grim.grimac.ml.RnnTrainingSettings;
import ac.grim.grimac.platform.api.command.PlayerSelector;
import ac.grim.grimac.platform.api.manager.cloud.CloudPlatformCommandArguments;
import ac.grim.grimac.platform.api.player.PlatformPlayer;
import ac.grim.grimac.platform.api.sender.Sender;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.incendo.cloud.Command;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.parser.standard.IntegerParser;
import org.incendo.cloud.parser.standard.StringParser;
import org.incendo.cloud.suggestion.SuggestionProvider;

import java.util.Locale;
import java.util.concurrent.CompletionException;

public class GrimRnn implements BuildableCommand {

    private static final SuggestionProvider<Sender> MODE_SUGGESTIONS =
            CommandUtils.fromStrings("legit", "cheat", "off");
    private static final SuggestionProvider<Sender> PARAMETER_SUGGESTIONS =
            CommandUtils.fromStrings("lr", "dr", "rdr", "wd", "gc", "ls", "batch", "th");

    @Override
    public void register(CommandManager<Sender> commandManager,
                         CloudPlatformCommandArguments arguments) {
        Command.Builder<Sender> rnn = commandManager.commandBuilder("grim", "grimac")
                .literal("rnn")
                .permission("grim.rnn");

        commandManager.command(rnn.literal("status").handler(this::handleStatus));
        commandManager.command(rnn.literal("dataset")
                .required("mode", StringParser.stringParser(), MODE_SUGGESTIONS)
                .required("target", arguments.singlePlayerSelectorParser())
                .handler(this::handleDataset));
        commandManager.command(rnn.literal("dataset")
                .required("mode", StringParser.stringParser(), MODE_SUGGESTIONS)
                .literal("all", "*")
                .handler(this::handleDatasetAll));
        commandManager.command(rnn.literal("train")
                .required("epochs", IntegerParser.integerParser(1))
                .handler(this::handleTrain));
        commandManager.command(rnn.literal("set")
                .required("parameter", StringParser.stringParser(), PARAMETER_SUGGESTIONS)
                .required("value", StringParser.stringParser())
                .handler(this::handleSet));
    }

    private void handleStatus(CommandContext<Sender> context) {
        Sender sender = context.sender();
        RnnService service = RnnService.INSTANCE;
        TextComponent.Builder message = Component.text()
                .append(Component.text("RNN status", NamedTextColor.GOLD))
                .append(statusLine("Service", service.status().name().toLowerCase(Locale.ROOT)))
                .append(statusLine("Model", service.isAvailable() ? "available" : "unavailable"))
                .append(statusLine("Dataset samples", Integer.toString(service.datasetCount())))
                .append(statusLine("Training", service.isTraining() ? "running" : "idle"));

        try {
            RnnTrainingSettings settings = service.trainingSettings();
            message.append(statusLine("Decision threshold", number(service.decisionThreshold())))
                    .append(statusLine("Settings", formatSettings(settings)));
        } catch (IllegalStateException exception) {
            message.append(statusLine("Decision threshold", "unavailable"))
                    .append(statusLine("Settings", "unavailable"));
        }
        sender.sendMessage(message.build());
    }

    private void handleDataset(CommandContext<Sender> context) {
        Sender sender = context.sender();
        RnnRecordingMode mode = parseMode(sender, context.get("mode"));
        if (mode == null) return;

        PlayerSelector selector = context.get("target");
        Sender targetSender = selector.getSinglePlayer();
        PlatformPlayer target = targetSender.getPlatformPlayer();
        if (target == null) {
            sendError(sender, "Target is offline.");
            return;
        }
        if (target.isExternalPlayer()) {
            sendError(sender, "Target is not on this server.");
            return;
        }
        if (!target.isOnline()) {
            sendError(sender, "Target is offline.");
            return;
        }
        if (GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(target.getUniqueId()) == null) {
            sendError(sender, "Target is exempt from Grim.");
            return;
        }

        RnnService.INSTANCE.setRecordingMode(target.getUniqueId(), mode);
        sender.sendMessage(Component.text("RNN dataset mode for ", NamedTextColor.GRAY)
                .append(Component.text(target.getName(), NamedTextColor.WHITE))
                .append(Component.text(" set to ", NamedTextColor.GRAY))
                .append(Component.text(mode.name().toLowerCase(Locale.ROOT), NamedTextColor.GREEN))
                .append(Component.text(".", NamedTextColor.GRAY)));
    }

    private void handleDatasetAll(CommandContext<Sender> context) {
        Sender sender = context.sender();
        RnnRecordingMode mode = parseMode(sender, context.get("mode"));
        if (mode == null) return;

        int count = 0;
        for (var player : GrimAPI.INSTANCE.getPlayerDataManager().getEntries()) {
            RnnService.INSTANCE.setRecordingMode(player.getUniqueId(), mode);
            count++;
        }
        sender.sendMessage(Component.text("RNN dataset mode set to ", NamedTextColor.GRAY)
                .append(Component.text(mode.name().toLowerCase(Locale.ROOT), NamedTextColor.GREEN))
                .append(Component.text(" for " + count + " player(s).", NamedTextColor.GRAY)));
    }

    private void handleTrain(CommandContext<Sender> context) {
        Sender sender = context.sender();
        int epochs = context.get("epochs");
        RnnService service = RnnService.INSTANCE;
        if (service.isTraining()) {
            sendError(sender, "RNN training is already running.");
            return;
        }

        var training = service.trainAsync(epochs);
        if (!training.isCompletedExceptionally()) {
            sender.sendMessage(Component.text("RNN training started for ", NamedTextColor.GRAY)
                    .append(Component.text(epochs, NamedTextColor.WHITE))
                    .append(Component.text(" epoch(s).", NamedTextColor.GRAY)));
        }
        training.whenComplete((result, throwable) -> runOnGlobalThread(() -> {
            if (!sender.isValid()) return;
            if (throwable != null) {
                sendError(sender, "RNN training failed: " + failureMessage(throwable));
                return;
            }
            sendTrainingResult(sender, result);
        }));
    }

    private void handleSet(CommandContext<Sender> context) {
        Sender sender = context.sender();
        String parameter = ((String) context.get("parameter")).toLowerCase(Locale.ROOT);
        String value = context.get("value");
        if (!isSupportedParameter(parameter)) {
            sendError(sender, "Parameter must be lr, dr, rdr, wd, gc, ls, batch, or th.");
            return;
        }
        RnnService service = RnnService.INSTANCE;
        try {
            if (parameter.equals("th")) {
                double threshold = parseDouble(value, "th");
                service.setDecisionThreshold(threshold);
                sendSettingChanged(sender, parameter, number(threshold));
                return;
            }

            RnnTrainingSettings current = service.trainingSettings();
            RnnTrainingSettings updated = updatedSettings(current, parameter, value);
            service.setTrainingSettings(updated);
            sendSettingChanged(sender, parameter,
                    parameter.equals("batch") ? Integer.toString(updated.batchSize())
                            : number(parseDouble(value, parameter)));
        } catch (IllegalArgumentException | IllegalStateException exception) {
            sendError(sender, "Unable to set RNN parameter: " + exception.getMessage());
        }
    }

    private static RnnTrainingSettings updatedSettings(RnnTrainingSettings current,
                                                       String parameter, String value) {
        if (parameter.equals("batch")) {
            int batchSize;
            try {
                batchSize = Integer.parseInt(value.trim());
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException("batch must be an integer", exception);
            }
            return new RnnTrainingSettings(current.learningRate(), current.dropoutRate(),
                    current.recurrentDropoutRate(), current.weightDecay(), current.gradientClip(),
                    current.labelSmoothing(), batchSize);
        }

        double parsed = parseDouble(value, parameter);
        return switch (parameter) {
            case "lr" -> new RnnTrainingSettings(parsed, current.dropoutRate(),
                    current.recurrentDropoutRate(), current.weightDecay(), current.gradientClip(),
                    current.labelSmoothing(), current.batchSize());
            case "dr" -> new RnnTrainingSettings(current.learningRate(), parsed,
                    current.recurrentDropoutRate(), current.weightDecay(), current.gradientClip(),
                    current.labelSmoothing(), current.batchSize());
            case "rdr" -> new RnnTrainingSettings(current.learningRate(), current.dropoutRate(),
                    parsed, current.weightDecay(), current.gradientClip(),
                    current.labelSmoothing(), current.batchSize());
            case "wd" -> new RnnTrainingSettings(current.learningRate(), current.dropoutRate(),
                    current.recurrentDropoutRate(), parsed, current.gradientClip(),
                    current.labelSmoothing(), current.batchSize());
            case "gc" -> new RnnTrainingSettings(current.learningRate(), current.dropoutRate(),
                    current.recurrentDropoutRate(), current.weightDecay(), parsed,
                    current.labelSmoothing(), current.batchSize());
            case "ls" -> new RnnTrainingSettings(current.learningRate(), current.dropoutRate(),
                    current.recurrentDropoutRate(), current.weightDecay(), current.gradientClip(),
                    parsed, current.batchSize());
            default -> throw new IllegalArgumentException(
                    "parameter must be lr, dr, rdr, wd, gc, ls, batch, or th");
        };
    }

    private static double parseDouble(String value, String parameter) {
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(parameter + " must be a number", exception);
        }
    }

    private static boolean isSupportedParameter(String parameter) {
        return switch (parameter) {
            case "lr", "dr", "rdr", "wd", "gc", "ls", "batch", "th" -> true;
            default -> false;
        };
    }

    private static Component statusLine(String label, String value) {
        return Component.newline()
                .append(Component.text(label + ": ", NamedTextColor.GRAY))
                .append(Component.text(value, NamedTextColor.WHITE));
    }

    private static String formatSettings(RnnTrainingSettings settings) {
        return "lr=" + number(settings.learningRate())
                + ", dr=" + number(settings.dropoutRate())
                + ", rdr=" + number(settings.recurrentDropoutRate())
                + ", wd=" + number(settings.weightDecay())
                + ", gc=" + number(settings.gradientClip())
                + ", ls=" + number(settings.labelSmoothing())
                + ", batch=" + settings.batchSize();
    }

    private static void sendTrainingResult(Sender sender, RnnTrainingResult result) {
        sender.sendMessage(Component.text("RNN training complete", NamedTextColor.GREEN)
                .append(statusLine("Best epoch",
                        result.selectedEpoch() + "/" + result.requestedEpochs()))
                .append(statusLine("Decision threshold", number(result.decisionThreshold())))
                .append(statusLine("Metrics", "precision=" + metric(result.precision())
                        + ", recall=" + metric(result.recall())
                        + ", f1=" + metric(result.f1())
                        + ", fpr=" + metric(result.falsePositiveRate())
                        + ", rocAuc=" + metric(result.rocAuc())
                        + ", prAuc=" + metric(result.precisionRecallAuc())
                        + ", validationLoss=" + metric(result.validationLoss()))));
    }

    private static void sendSettingChanged(Sender sender, String parameter, String value) {
        sender.sendMessage(Component.text("RNN parameter ", NamedTextColor.GRAY)
                .append(Component.text(parameter, NamedTextColor.WHITE))
                .append(Component.text(" set to ", NamedTextColor.GRAY))
                .append(Component.text(value, NamedTextColor.GREEN))
                .append(Component.text(".", NamedTextColor.GRAY)));
    }

    private static void sendError(Sender sender, String message) {
        sender.sendMessage(Component.text(message, NamedTextColor.RED));
    }

    private static RnnRecordingMode parseMode(Sender sender, String input) {
        try {
            return RnnRecordingMode.valueOf(input.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            sendError(sender, "Mode must be legit, cheat, or off.");
            return null;
        }
    }

    private static void runOnGlobalThread(Runnable task) {
        GrimAPI.INSTANCE.getScheduler().getGlobalRegionScheduler().run(
                GrimAPI.INSTANCE.getGrimPlugin(), task);
    }

    private static String failureMessage(Throwable throwable) {
        Throwable cause = throwable;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        String message = cause.getMessage();
        return message == null || message.isBlank() ? cause.getClass().getSimpleName() : message;
    }

    private static String number(double value) {
        return Double.toString(value);
    }

    private static String metric(double value) {
        return String.format(Locale.ROOT, "%.6f", value);
    }
}
