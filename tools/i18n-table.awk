# Builds a back-translation table: one row per line of back.tsv.
# Usage: awk -f tools/i18n-table.awk app/src/main/res/values/strings.xml exceptions.tsv back.tsv
# exceptions.tsv lines: key TAB verdict TAB note   (a key not listed has the verdict "match")
# back.tsv lines:       key TAB back-translation
FNR == 1 { fileno++ }
fileno == 1 && /^    <string name="/ {
    line = $0
    sub(/^    <string name="/, "", line)
    key = line
    sub(/".*$/, "", key)
    text = line
    sub(/^[^>]*>/, "", text)
    sub(/<[^>]*>$/, "", text)
    gsub(/\\'/, "'", text)
    gsub(/\|/, "\\|", text)
    english[key] = text
    next
}
fileno == 2 {
    n = split($0, f, "\t")
    verdict[f[1]] = f[2]
    note[f[1]] = (n > 2 ? f[3] : "")
    next
}
fileno == 3 {
    n = split($0, f, "\t")
    key = f[1]
    back = f[2]
    gsub(/\|/, "\\|", back)
    v = (key in verdict) ? verdict[key] : "match"
    print "| " key " | " english[key] " | " back " | " v (note[key] != "" ? ": " note[key] : "") " |"
}
