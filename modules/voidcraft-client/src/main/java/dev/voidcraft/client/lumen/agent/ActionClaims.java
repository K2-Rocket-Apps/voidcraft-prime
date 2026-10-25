package dev.voidcraft.client.lumen.agent;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether an answer in words says the ship did something, or is doing it: the agent's check that Lumen never reports
 * an action no tool performed. The local Gemma 4 E4B answered "Shields are being raised. Autopilot is holding
 * station." with no tool call at all, and "The contact designated as the drone has been designated as the navigation
 * target. Autopilot is now set to follow the drone." after reading only the sensors; the ship did nothing either time
 * (2026-10-24).
 *
 * <p>Conservative English patterns, kept here and nowhere else, judged one sentence at a time. A question claims
 * nothing, and neither does a sentence that says something was not done ("could not", "unable", "isn't").
 *
 * <ul>
 *   <li>{@link #claimsAnAction}: a perfect or progressive construction with a ship's verb ("has been designated", "are
 *       being raised", "is now set to", "is now following", "raising shields"). Whatever was read before it, this
 *       says something was done.
 *   <li>{@link #claimsAnything}: that, or a word that reports what the ship is doing ("raised", "holding station",
 *       "following", "locked", "done"). Only a claim when no tool at all ran: after a read, "All shields are raised"
 *       is the reading.
 * </ul>
 */
final class ActionClaims {

    /** A ship's verbs as they follow "has been", "are being" or "is now". */
    private static final String DONE = "set|designated|raised|lowered|engaged|disengaged|locked|fired|launched"
            + "|activated|deactivated|selected|targeted|ordered|released|stopped|started|diverted|powered|taken"
            + "|plotted|laid in|charged";

    /** What a ship is doing, as it follows "is now". */
    private static final String DOING = "following|holding|firing|towing|orbiting|tracking|targeting|charging";

    /** What the computer says it is doing, or will do, to the ship: "I am now setting", "I'll set", "Setting the". */
    private static final String CHANGING = "setting|engaging|disengaging|raising|lowering|designating|locking|plotting"
            + "|laying in|taking|moving|turning|bringing|changing|adjusting|targeting|selecting|launching|activating"
            + "|routing|diverting|powering|starting|stopping|releasing|opening|closing|firing";

    private static final String CHANGE = "set|engage|disengage|raise|lower|designate|lock|plot|lay in|take|move|turn"
            + "|bring|change|adjust|target|select|launch|activate|route|divert|power|start|stop|release|open|close|fire"
            + "|follow|hold|tow|orbit|track";

    private static final Pattern ACTION = Pattern.compile("\\b(?:(?:has|have) been|(?:is|are) being|(?:is|are) now)"
            + " (?:" + DONE + ")\\b"
            + "|\\b(?:(?:is|are) )?now (?:" + DOING + ")\\b"
            + "|\\bcourse (?:is )?(?:set|laid in|plotted)\\b|\\bsetting (?:a )?course\\b"
            + "|\\b(?:raising|lowering) (?:the )?shields\\b|\\btorpedo(?:es)? away\\b"
            // The same E4B, after reading the sensors: "I am now setting the autopilot to follow it." (2026-10-25).
            // Any first-person progressive or promise is an action only a tool can make true: "I am now ordering the"
            // ship to follow it" came next (2026-10-25), and no list of verbs keeps up with a model's phrasing.
            + "|\\b(?:i am|i['’]m|we are|we['’]re)(?: now)? [a-z]+ing\\b"
            + "|\\b(?:i will|i['’]ll|we will|we['’]ll|i shall)(?: now)? [a-z]+\\b"
            + "|^\\s*(?:now )?(?:" + CHANGING + ") (?:the|a|an|our|her|its|all|full|power|course|shields?)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern STATE = Pattern.compile("\\b(?:is now|are now|has been|have been|is being|are being"
            + "|raised|lowered|engaged|disengaged|set to|holding station|holding position|following|designated"
            + "|locked|firing|fired|launched|activated|deactivated|underway|en route|on course|done)\\b",
            Pattern.CASE_INSENSITIVE);

    /** A ship's systems, and a statement about how they stand. */
    private static final Pattern SYSTEM = Pattern.compile("\\b(?:shields?|autopilot|helm|course|phasers?|torpedo(?:es)?"
            + "|weapons?|engines?|thrusters?|reactors?|warp|tractor|hull|power|sensors?|contacts?|drone|target)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern STANDS = Pattern.compile("\\b(?:is|are|was|were|has|have|had|now|currently|complete"
            + "|completed|set|ready|online|offline|up|down|active|inactive)\\b", Pattern.CASE_INSENSITIVE);
    /** What the computer could do, or asks: not a statement of how the ship stands. */
    private static final Pattern CAPABILITY = Pattern.compile("\\b(?:can|cannot|could|would|should|may|might)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern NEGATION = Pattern.compile("\\b(?:not|never|cannot|unable|failed|refused|nothing)\\b"
            + "|n['’]t\\b", Pattern.CASE_INSENSITIVE);

    /** One sentence or clause, with whatever ends it. */
    private static final Pattern SENTENCE = Pattern.compile("[^.!?;\\n]+[.!?;\\n]*");

    private ActionClaims() {
    }

    /**
     * @param words an answer
     * @return whether it says the ship did, or is doing, something, whatever was read before it
     */
    static boolean claimsAnAction(String words) {
        return anySentence(words, ACTION);
    }

    /**
     * @param words an answer
     * @return whether it says anything about what the ship did or is doing, which only a tool can know
     */
    static boolean claimsAnything(String words) {
        return anySentence(words, ACTION) || anySentence(words, STATE);
    }

    /**
     * For an answer given with no tool run at all: whether it states how any of the ship's systems stand. Nothing was
     * read, so any such statement is made up, a negative one included: "Shield activation is complete. Autopilot is"
     * currently not set to hold station." (Gemma 4 E4B, 2026-10-25, having called nothing).
     *
     * @param words an answer
     * @return whether it says how the ship stands, other than in a question or in what the computer could do
     */
    static boolean statesTheShip(String words) {
        Matcher sentence = SENTENCE.matcher(words);
        while (sentence.find()) {
            String one = sentence.group();
            if (one.indexOf('?') < 0 && !CAPABILITY.matcher(one).find() && SYSTEM.matcher(one).find()
                    && STANDS.matcher(one).find()) {
                return true;
            }
        }
        return false;
    }

    private static boolean anySentence(String words, Pattern claim) {
        Matcher sentence = SENTENCE.matcher(words);
        while (sentence.find()) {
            String one = sentence.group();
            if (one.indexOf('?') < 0 && !NEGATION.matcher(one).find() && claim.matcher(one).find()) {
                return true;
            }
        }
        return false;
    }
}
