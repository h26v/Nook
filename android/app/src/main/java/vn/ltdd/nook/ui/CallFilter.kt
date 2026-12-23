package vn.ltdd.nook.ui

import vn.ltdd.nook.data.CallDirection
import vn.ltdd.nook.data.CallLog

/** Views of the call history. */
enum class CallFilter {
    All, Missed, Incoming, Outgoing;

    fun accepts(call: CallLog): Boolean = when (this) {
        All -> true
        Missed -> call.direction == CallDirection.Missed
        // Declining is a choice, so it counts as a call received and not as a missed one.
        Incoming -> call.direction == CallDirection.Incoming || call.direction == CallDirection.Declined
        Outgoing -> call.direction == CallDirection.Outgoing
    }
}
