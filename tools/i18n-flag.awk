# Marks the rows of a back-translation table whose English and back-translation differ most: few shared long words, or a
# different count of negations. The rows are printed in full for reading; the others as a key and a score.
# Usage: awk -f tools/i18n-flag.awk table.md
function words(s, set,    n, i, w, a) {
    s = tolower(s)
    gsub(/[^a-z0-9%$]+/, " ", s)
    n = split(s, a, " ")
    for (i = 1; i <= n; i++) if (length(a[i]) > 3) set[a[i]] = 1
}
function negs(s,    c, a, n, i) {
    s = tolower(s)
    c = 0
    n = split(s, a, /[^a-z']+/)
    for (i = 1; i <= n; i++) if (a[i] ~ /^(not|no|never|cannot|nothing|nobody|none|without|n't)$/ || a[i] ~ /n't$/) c++
    return c
}
{
    n = split($0, f, " \\| ")
    key = f[1]; sub(/^\| /, "", key)
    en = f[2]; back = f[3]
    delete e; delete b
    words(en, e); words(back, b)
    total = 0; shared = 0
    for (w in e) { total++; if (w in b) shared++ }
    score = (total > 0) ? shared / total : 1
    flag = (score < 0.6 || negs(en) != negs(back))
    if (flag) print "CHECK " sprintf("%.2f", score) " " $0
    else print "ok    " sprintf("%.2f", score) " " key
}
