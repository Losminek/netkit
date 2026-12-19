package cz.netkit.app.diagnose

import cz.netkit.app.R
import cz.netkit.shared.diagnose.Conclusion
import cz.netkit.shared.diagnose.DiagnosisStep
import cz.netkit.shared.diagnose.StepStatus

internal val Conclusion.label get() = when (this) {
    Conclusion.OFFLINE -> R.string.d75_offline
    Conclusion.PORTAL -> R.string.d75_login
    Conclusion.DHCP -> R.string.d75_dhcp
    Conclusion.DNS -> R.string.d75_dns_fault
    Conclusion.PRIVATE_DNS -> R.string.d75_private_fault
    Conclusion.UPSTREAM -> R.string.d75_upstream
    Conclusion.PASSED -> R.string.d75_passed
    Conclusion.VALIDATED_WITHOUT_ECHO -> R.string.d75_validated_without_echo
    Conclusion.INCONCLUSIVE -> R.string.d75_inconclusive
}

internal val DiagnosisStep.label get() = when (this) {
    DiagnosisStep.CONNECTION -> R.string.d75_connection
    DiagnosisStep.ADDRESS -> R.string.d75_address
    DiagnosisStep.GATEWAY -> R.string.d75_gateway
    DiagnosisStep.DNS -> R.string.d75_dns
    DiagnosisStep.INTERNET -> R.string.d75_internet
    DiagnosisStep.PORTAL -> R.string.d75_portal
}

internal val StepStatus.label get() = when (this) {
    StepStatus.OK -> R.string.d75_ok
    StepStatus.NOTE -> R.string.d75_note
    StepStatus.WARNING -> R.string.d75_warning
    StepStatus.ERROR -> R.string.d75_error
    StepStatus.UNKNOWN -> R.string.d75_unknown
    StepStatus.SKIPPED -> R.string.d75_skipped
}
