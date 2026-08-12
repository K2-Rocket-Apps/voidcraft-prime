package dev.voidcraft.verification.issue3.spec;

/**
 * One rule violation found in the budget specification.
 *
 * <p>{@code code} is the stable rule name that {@code spec/negative/mutations.txt}
 * targets, so a mutation proves detection rather than letting the checker define
 * its own result. {@code line} is the 1-based line of the offending record, or 0
 * for a rule that is about the file as a whole.</p>
 */
public record Finding(String code, int line, String detail) implements Comparable<Finding> {

    @Override
    public int compareTo(Finding other) {
        int byCode = code.compareTo(other.code);
        if (byCode != 0) {
            return byCode;
        }
        int byLine = Integer.compare(line, other.line);
        return byLine != 0 ? byLine : detail.compareTo(other.detail);
    }

    public String render() {
        return code + " line=" + line + " " + detail;
    }
}
