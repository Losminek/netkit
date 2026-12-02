package cz.netkit.shared.lan

/** IANA DNS RCODEs. Unassigned values keep their number in the caller's diagnostic. */
fun dnsRcodeName(code: Int): String? = when (code) {
    0 -> "NOERROR"
    1 -> "FORMERR"
    2 -> "SERVFAIL"
    3 -> "NXDOMAIN"
    4 -> "NOTIMP"
    5 -> "REFUSED"
    6 -> "YXDOMAIN"
    7 -> "YXRRSET"
    8 -> "NXRRSET"
    9 -> "NOTAUTH"
    10 -> "NOTZONE"
    11 -> "DSOTYPENI"
    16 -> "BADVERS/BADSIG"
    17 -> "BADKEY"
    18 -> "BADTIME"
    19 -> "BADMODE"
    20 -> "BADNAME"
    21 -> "BADALG"
    22 -> "BADTRUNC"
    23 -> "BADCOOKIE"
    else -> null
}
