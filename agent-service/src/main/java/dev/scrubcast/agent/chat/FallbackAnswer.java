package dev.scrubcast.agent.chat;

import dev.scrubcast.agent.launch.LaunchTools;
import java.util.List;
import org.springframework.stereotype.Component;

// What people get while the LLM is down: the next Florida launch, straight from the tools
@Component
public class FallbackAnswer {

    private static final String INTRO =
            "The AI part of Scrubcast is unavailable right now, so this is a plain summary. ";

    private final LaunchTools tools;

    public FallbackAnswer(LaunchTools tools) {
        this.tools = tools;
    }

    Answer build() {
        var next = tools.getUpcomingLaunches(30).launches().stream()
                .filter(l -> l.site() != null && l.site().contains("FL")).findFirst();
        if (next.isEmpty()) {
            return answer("No Florida launch is scheduled in the next 30 days.", "getUpcomingLaunches");
        }
        var launch = next.get();
        var p = tools.getScrubPrediction(launch.launchId());
        var text = "The next Florida launch is " + launch.name() + " from " + launch.pad() + ", planned for "
                + launch.liftoff() + ". ";
        text += p.weatherScrubChancePercent() == null ? p.note()
                : "The chance of a launch site weather scrub is " + p.weatherScrubChancePercent() + "%, based on the "
                        + p.basedOn() + ".";
        if (p.officialViolationChancePercent() != null) {
            text += " The official chance of violating a weather rule is " + p.officialViolationChancePercent() + "%.";
        }
        return answer(text, "getUpcomingLaunches", "getScrubPrediction");
    }

    private static Answer answer(String text, String... tools) {
        return new Answer(INTRO + text, List.of(tools), true, List.of(), List.of(), true);
    }
}
