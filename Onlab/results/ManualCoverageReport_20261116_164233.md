# Manual (golden) test suite - object coverage

Every scenario below was solved by Refinery against the metamodel, therefore the manual reference suite is formally validated as well.

## REQ_01

> IF the trainSpeed is ZeroSpeed THEN the ComputerA OR ComputerB must send StandstillBubble to the following Component(s): TrainControlComponent via trainControlPort OR PassengerDisplayComponent via passengerDisplayPort OR OperationScreen via screenPort.

**Manual object coverage: 7 / 7 (100.0%)** over 14 instance model(s) generated from 2 hand-written scenario(s).

| Item | Pattern | Trace | Covered | Witnessing models |
| --- | --- | --- | --- | --- |
| I01_C1_ZeroSpeed | `ZeroSpeed(x)` | C1 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I01_C1N_NotZeroSpeed | `NOT ZeroSpeed(x)` | C1 | yes | M11, M12, M13, M14 |
| I01_E_StandstillExists | `StandstillBubble(x) [when ZeroSpeed]` | E* | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I01_E_TrainControl | `allowedBubbles(trainControlPort, y:StandstillBubble)` | E1 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I01_E_PassengerDisplay | `allowedBubbles(passengerDisplayPort, y:StandstillBubble)` | E2 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I01_E_SCR | `allowedBubbles(screenPort, y:StandstillBubble)` | E3 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I01_EN_NoStandstillTrainControl | `NOT allowedBubbles(trainControlPort, y:StandstillBubble)` | E1 | yes | M11, M12, M13, M14 |

## REQ_02

> IF the train event is Arrival AND the doors are DoorsOpen THEN the PassengerDisplayComponent must receive an ArrivalEvent via passengerDisplayPort.

**Manual object coverage: 7 / 7 (100.0%)** over 14 instance model(s) generated from 2 hand-written scenario(s).

| Item | Pattern | Trace | Covered | Witnessing models |
| --- | --- | --- | --- | --- |
| I02_C1_Arrival | `Arrival(x)` | C1 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I02_C1N_NotArrival | `NOT Arrival(x)` | C1 | yes | M11, M12, M13, M14 |
| I02_C2_DoorsOpen | `DoorsOpen(x)` | C2 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I02_C2N_DoorsNotOpen | `NOT DoorsOpen(x)` | C2 | yes | M11, M12, M13, M14 |
| I02_E_ArrivalEventExists | `ArrivalEvent(x)` | E1 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I02_E_PassengerDisplay_Arrival | `allowedBubbles(passengerDisplayPort, y:ArrivalEvent)` | E1 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I02_EN_PassengerDisplay_NoArrival | `NOT allowedBubbles(passengerDisplayPort, y:ArrivalEvent)` | E1 | yes | M11, M12, M13, M14 |

## REQ_03

> IF the train event is Departure AND the speed is MovingSpeed THEN the TrainControlComponent must receive a DepartureEvent bubble via trainControlPort.

**Manual object coverage: 7 / 7 (100.0%)** over 14 instance model(s) generated from 2 hand-written scenario(s).

| Item | Pattern | Trace | Covered | Witnessing models |
| --- | --- | --- | --- | --- |
| I03_C1_Departure | `Departure(x)` | C1 | yes | M11, M12, M13, M14 |
| I03_C1N_NotDeparture | `NOT Departure(x)` | C1 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I03_C2_MovingSpeed | `MovingSpeed(x)` | C2 | yes | M11, M12, M13, M14 |
| I03_C2N_NotMovingSpeed | `NOT MovingSpeed(x)` | C2 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I03_E_DepartureEventExists | `DepartureEvent(x)` | E1 | yes | M11, M12, M13, M14 |
| I03_E_TrainControl_Departure | `allowedBubbles(trainControlPort, y:DepartureEvent)` | E1 | yes | M11, M12, M13, M14 |
| I03_EN_TrainControl_NoDeparture | `NOT allowedBubbles(trainControlPort, y:DepartureEvent)` | E1 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |

## REQ_04

> IF the train is in an Arrival event, THEN both the TrainControlComponent via trainControlPort AND the OperationScreen via screenPort must receive an ArrivalEvent, AND NO DepartureEvent is allowed in these ports.

**Manual object coverage: 7 / 7 (100.0%)** over 14 instance model(s) generated from 2 hand-written scenario(s).

| Item | Pattern | Trace | Covered | Witnessing models |
| --- | --- | --- | --- | --- |
| I04_C1_Arrival | `Arrival(x)` | C1 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I04_C1N_NotArrival | `NOT Arrival(x)` | C1 | yes | M11, M12, M13, M14 |
| I04_E_ArrivalEventExists | `ArrivalEvent(x)` | E1 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I04_E_TrainControl_Arrival | `allowedBubbles(trainControlPort, y:ArrivalEvent)` | E1 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I04_E_SCR_Arrival | `allowedBubbles(screenPort, y:ArrivalEvent)` | E2 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I04_E_TrainControl_NoDeparture | `NOT allowedBubbles(trainControlPort, y:DepartureEvent) [when Arrival]` | E3 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I04_E_SCR_NoDeparture | `NOT allowedBubbles(screenPort, y:DepartureEvent) [when Arrival]` | E3 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |

## REQ_05

> IF the train event is Departure AND the doors are DoorsClosed THEN all target ports (TrainControlComponent, PassengerDisplayComponent, and OperationScreen) must receive a DepartureEvent, and simultaneously ensure that neither ArrivalEvent nor StandstillBubble are generated.

**Manual object coverage: 10 / 10 (100.0%)** over 14 instance model(s) generated from 2 hand-written scenario(s).

| Item | Pattern | Trace | Covered | Witnessing models |
| --- | --- | --- | --- | --- |
| I05_C1_Departure | `Departure(x)` | C1 | yes | M11, M12, M13, M14 |
| I05_C1N_NotDeparture | `NOT Departure(x)` | C1 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I05_C2_DoorsClosed | `DoorsClosed(x)` | C2 | yes | M11, M12, M13, M14 |
| I05_C2N_NotDoorsClosed | `NOT DoorsClosed(x)` | C2 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I05_E_DepartureEventExists | `DepartureEvent(x)` | E* | yes | M11, M12, M13, M14 |
| I05_E_TrainControl_Dep | `allowedBubbles(trainControlPort, y:DepartureEvent)` | E1 | yes | M11, M12, M13, M14 |
| I05_E_PassengerDisplay_Dep | `allowedBubbles(passengerDisplayPort, y:DepartureEvent)` | E2 | yes | M11, M12, M13, M14 |
| I05_E_SCR_Dep | `allowedBubbles(screenPort, y:DepartureEvent)` | E3 | yes | M11, M12, M13, M14 |
| I05_E_NoArrivalEvent | `NOT ArrivalEvent(x) [when Departure]` | E4 | yes | M11, M12, M13, M14 |
| I05_E_NoStandstill | `NOT StandstillBubble(x) [when Departure]` | E5 | yes | M11, M12, M13, M14 |

## REQ_06

> IF the train event is EmergencyStop, caused either by ObstacleDetected OR by PassengerAlarm, THEN the ComputerA AND ComputerB must send an EmergencyBubble to the TrainControlComponent via trainControlPort, the PassengerDisplayComponent via passengerDisplayPort, the OperationScreen via screenPort AND to both Wayside units via wayside1Port AND wayside2Port. IF the EmergencyStop happens WithinStoppingWindow THEN the doors must be DoorsOpen AND an EvacuationBubble must be sent to the PassengerDisplayComponent via passengerDisplayPort AND to the OperationScreen via screenPort; IF it happens OutsideStoppingWindow THEN the doors must remain DoorsClosed AND NO EvacuationBubble is allowed. During an EmergencyStop NO ArrivalEvent, DepartureEvent OR StandstillBubble is allowed.

**Manual object coverage: 22 / 22 (100.0%)** over 24 instance model(s) generated from 3 hand-written scenario(s).

| Item | Pattern | Trace | Covered | Witnessing models |
| --- | --- | --- | --- | --- |
| I06_C1_Emergency | `EmergencyStop(x)` | C1 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20, M21, M22, M23, M24 |
| I06_C1N_NoEmergency | `NOT EmergencyStop(x)` | C1 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I06_C2_CauseObstacle | `emCause(x:EmergencyStop, y:ObstacleDetected)` | C2 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20 |
| I06_C3_CausePassengerAlarm | `emCause(x:EmergencyStop, y:PassengerAlarm)` | C3 | yes | M21, M22, M23, M24 |
| I06_C4_WithinWindow | `emWindow(x:EmergencyStop, y:WithinStoppingWindow)` | C4 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20 |
| I06_C4N_OutsideWindow | `emWindow(x:EmergencyStop, y:OutsideStoppingWindow)` | C4 | yes | M21, M22, M23, M24 |
| I06_E_EmergencyBubbleExists | `EmergencyBubble(x) [when EmergencyStop]` | E1-E5 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20, M21, M22, M23, M24 |
| I06_E_TrainControl_Emergency | `allowedBubbles(trainControlPort, y:EmergencyBubble)` | E1 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20, M21, M22, M23, M24 |
| I06_E_PassengerDisplay_Emergency | `allowedBubbles(passengerDisplayPort, y:EmergencyBubble)` | E2 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20, M21, M22, M23, M24 |
| I06_E_SCR_Emergency | `allowedBubbles(screenPort, y:EmergencyBubble)` | E3 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20, M21, M22, M23, M24 |
| I06_E_Wayside1_Emergency | `allowedBubbles(wayside1Port, y:EmergencyBubble)` | E4 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20, M21, M22, M23, M24 |
| I06_E_Wayside2_Emergency | `allowedBubbles(wayside2Port, y:EmergencyBubble)` | E5 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20, M21, M22, M23, M24 |
| I06_EN_TrainControl_NoEmergency | `NOT allowedBubbles(trainControlPort, y:EmergencyBubble)` | E1 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M9, M10 |
| I06_E_DoorsOpenAtPlatform | `emDoors(x:EmergencyStop, y:DoorsOpen)` | E6 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20 |
| I06_E_DoorsClosedBetween | `emDoors(x:EmergencyStop, y:DoorsClosed)` | E9 | yes | M21, M22, M23, M24 |
| I06_E_EvacuationExists | `EvacuationBubble(x) [when EmergencyStop]` | E7-E8 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20 |
| I06_E_PassengerDisplay_Evacuation | `allowedBubbles(passengerDisplayPort, y:EvacuationBubble)` | E7 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20 |
| I06_E_SCR_Evacuation | `allowedBubbles(screenPort, y:EvacuationBubble)` | E8 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20 |
| I06_EN_NoEvacuation | `NOT EvacuationBubble(x) [when EmergencyStop]` | E10 | yes | M21, M22, M23, M24 |
| I06_EN_NoArrivalEvent | `NOT ArrivalEvent(x) [when EmergencyStop]` | E11 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20, M21, M22, M23, M24 |
| I06_EN_NoDepartureEvent | `NOT DepartureEvent(x) [when EmergencyStop]` | E12 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20, M21, M22, M23, M24 |
| I06_EN_NoStandstill | `NOT StandstillBubble(x) [when EmergencyStop]` | E13 | yes | M11, M12, M13, M14, M15, M16, M17, M18, M19, M20, M21, M22, M23, M24 |

## REQ_07

> IF the train event is Arrival THEN the ControlScreen of both VehicleComputers must display the StandstillBubble via HidAPort AND HidBPort.

New behaviour: the scenarios are solved together with the hidden reference rules (`src/main/resources/coverage/reference/REQ_07.problem`).

**Manual object coverage: 5 / 5 (100.0%)** over 6 instance model(s) generated from 2 hand-written scenario(s).

| Item | Pattern | Trace | Covered | Witnessing models |
| --- | --- | --- | --- | --- |
| I07_C1_Arrival | `Arrival(x)` | C1 | yes | M1, M2 |
| I07_C1N_NotArrival | `NOT Arrival(x)` | C1 | yes | M3, M4, M5, M6 |
| I07_E_HidA_Standstill | `moduleAllowedBubbles(HidAPort, y:StandstillBubble) [when Arrival]` | E1 | yes | M1, M2 |
| I07_E_HidB_Standstill | `moduleAllowedBubbles(HidBPort, y:StandstillBubble) [when Arrival]` | E2 | yes | M1, M2 |
| I07_EN_HidA_NoStandstill | `NOT moduleAllowedBubbles(HidAPort, y:StandstillBubble)` | E1 | yes | M3, M4, M5, M6 |

## REQ_08

> IF the train event is EmergencyStop caused by PassengerAlarm AND it happens WithinStoppingWindow, THEN the ControlScreen of both VehicleComputers must display the EvacuationBubble via HidAPort AND HidBPort. IF the EmergencyStop is caused by ObstacleDetected, THEN NO EvacuationBubble may be displayed on any ControlScreen.

New behaviour: the scenarios are solved together with the hidden reference rules (`src/main/resources/coverage/reference/REQ_08.problem`).

**Manual object coverage: 7 / 7 (100.0%)** over 17 instance model(s) generated from 3 hand-written scenario(s).

| Item | Pattern | Trace | Covered | Witnessing models |
| --- | --- | --- | --- | --- |
| I08_C1_PassengerAlarm | `emCause(x:EmergencyStop, y:PassengerAlarm)` | C1 | yes | M9, M10, M11, M12, M13, M14, M15, M16, M17 |
| I08_C2_WithinWindow | `emWindow(x:EmergencyStop, y:WithinStoppingWindow)` | C2 | yes | M1, M2, M3, M4, M5, M6, M7, M8, M13, M14, M15, M16, M17 |
| I08_C2N_OutsideWindow | `emWindow(x:EmergencyStop, y:OutsideStoppingWindow)` | C2 | yes | M9, M10, M11, M12 |
| I08_C3_ObstacleDetected | `emCause(x:EmergencyStop, y:ObstacleDetected)` | C3 | yes | M1, M2, M3, M4, M5, M6, M7, M8 |
| I08_E_HidA_Evacuation | `moduleAllowedBubbles(HidAPort, y:EvacuationBubble) [when PassengerAlarm]` | E1 | yes | M13, M14, M15, M16, M17 |
| I08_E_HidB_Evacuation | `moduleAllowedBubbles(HidBPort, y:EvacuationBubble) [when PassengerAlarm]` | E2 | yes | M13, M14, M15, M16, M17 |
| I08_EN_HidA_NoEvacuation | `NOT moduleAllowedBubbles(HidAPort, y:EvacuationBubble) [when EvacuationBubble]` | E3 | yes | M1, M2, M3, M4, M5, M6, M7, M8 |

