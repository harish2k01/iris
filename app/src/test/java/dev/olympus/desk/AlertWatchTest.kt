package dev.olympus.desk
import org.junit.Assert.*
import org.junit.Test
import dev.olympus.desk.data.LabEvent
class AlertWatchTest{
 private fun event(state:String="Firing",kind:String="warning",source:String="Prometheus")=LabEvent(source,"Alert","",kind,id="one",state=state)
 @Test fun notificationsDoNotRepeatUnchangedState(){assertTrue(alertCandidates(listOf(event()),mapOf("one" to "Firing"),true,true).isEmpty())}
 @Test fun informationalAndPendingAreNotPages(){assertTrue(alertCandidates(listOf(event(kind="info"),event(state="Pending")),emptyMap(),true,true).isEmpty())}
 @Test fun recoveryRequiresAnObservedFiring(){assertTrue(alertCandidates(listOf(event("Resolved")),emptyMap(),true,true).isEmpty());assertEquals(1,alertCandidates(listOf(event("Resolved")),mapOf("one" to "Firing"),true,true).size)}
 @Test fun incomingRobustaWarningsNotifyWithoutPagingOldKubernetesEvents(){assertEquals(1,alertCandidates(listOf(event("Observed",source="Robusta")),emptyMap(),true,false).size);assertTrue(alertCandidates(listOf(event("Observed",source="Kubernetes")),emptyMap(),true,false).isEmpty())}
 @Test fun changedSeverityIsNotSuppressedAsADuplicate(){assertEquals(1,alertCandidates(listOf(event(kind="critical")),mapOf("one" to "Firing|warning"),true,true).size);assertTrue(alertCandidates(listOf(event()),mapOf("one" to "Firing|warning"),true,true).isEmpty())}
 @Test fun arrActivityRespectsTheAppNotificationToggle(){assertEquals(1,alertCandidates(listOf(event("Activity",source="Sonarr")),emptyMap(),true,false).size);assertTrue(alertCandidates(listOf(event("Activity",source="Sonarr")),emptyMap(),false,false).isEmpty())}
 @Test fun silenceOnlyAppliesToTheSelectedIncidentUntilExpiry() {
  val mutes = mapOf("one" to 5_000L)
  assertTrue(incidentIsSilenced("one", mutes, 4_999L))
  assertFalse(incidentIsSilenced("two", mutes, 4_999L))
  assertFalse(incidentIsSilenced("one", mutes, 5_000L))
 }
}