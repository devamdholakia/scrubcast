package dev.scrubcast.agent.chat;

import java.util.List;

// ungroundedNumbers is empty when every number came from a tool. firstTryUngrounded shows what the check caught
public record Answer(String text, List<String> toolsUsed, boolean grounded, List<String> ungroundedNumbers,
        List<String> firstTryUngrounded, boolean fallback) {}
