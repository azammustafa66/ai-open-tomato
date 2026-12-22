package com.tomato.live.support.service;

import com.tomato.live.support.model.Intent;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Keyword intent for the rules fallback. A delay word wins over a location word ("it's late, where is it?" is a
 * why-late question). Whole words only, case ignored, so "chocolate" is not "late" and "anywhere" is not "where".
 */
@Component
public class IntentClassifier {

    private static final Pattern WHY_LATE = Pattern.compile(
            "\\b(why|late|later|delay|delays|delayed|slow|so long|too long|taking)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WHERE = Pattern.compile(
            "\\b(where|status|eta|when|arrive|arriving|how long|track|tracking|coming|here)\\b",
            Pattern.CASE_INSENSITIVE);

    Intent classify(String question) {
        if (WHY_LATE.matcher(question).find()) {
            return Intent.WHY_LATE;
        }
        if (WHERE.matcher(question).find()) {
            return Intent.WHERE;
        }
        return Intent.OTHER;
    }
}
