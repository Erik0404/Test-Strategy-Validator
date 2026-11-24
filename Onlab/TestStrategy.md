# Test Strategy Sample

**Requirement:** IF the trainSpeed is ZeroSpeed
Than the Computer shall send StandstillBubble to the following Component(s):
TrainControlComponent via trainControlPort OR PassengerDisplayComponent via passengerDisplayPort OR OperationScreen via screenPort.

### Conditions
- **C1**: trainSpeed is ZeroSpeed *(Source: "trainSpeed is ZeroSpeed")*

### Expectations
- **E1**: send StandstillBubble to TrainControlComponent via trainControlPort *(Source: "TrainControlComponent via trainControlPort")*
- **E2**: send StandstillBubble to PassengerDisplayComponent via passengerDisplayPort *(Source: "PassengerDisplayComponent via passengerDisplayPort")*
- **E3**: send StandstillBubble to OperationScreen via screenPort *(Source: "OperationScreen via screenPort")*

### Rules
- C1 => E1, E2, E3

### Coverage
| C1 | Expected | Covered |
| --- | --- | --- |
| False | - | - |
| True | E1 && E2 && E3 | Test01: Step02 |
