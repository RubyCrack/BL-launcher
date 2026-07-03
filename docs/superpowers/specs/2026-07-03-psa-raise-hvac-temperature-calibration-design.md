# PSA Raise HVAC temperature calibration

## Context

The OEM `HvacInfo` parcel confirms that float indexes 10, 11 and 14 are the
front-left, front-right and exterior temperatures. For the selected Citroen
C4L 2010-2012 Raise profile, `RePsaProtocol` decodes the two requested cabin
temperatures as `raw * 0.5`, while the sibling PSA implementation applies the
missing `-2 C` calibration. HOME displays the resulting values without another
conversion.

## Design

Read the selected OEM CAN configuration before registering the passive CAN
listener. Enable a `-2 C` setpoint calibration only when the configuration is
Citroen, C4L, 2010-2012 and Raise. Other profiles receive no calibration.

`PSA_HVAC` will expose the calibrated values as `leftC` and `rightC`. During
field validation it will also retain the untouched decoder values as
`oemLeftC` and `oemRightC`. Exterior temperature is never calibrated.

Unknown OEM sentinels remain unknown and must not become numeric temperatures.
Configuration-read failure defaults to no correction rather than guessing.

## Verification

Unit tests cover profile matching, nonmatching profiles, the two-degree
calibration, unknown values and the complete HVAC diagnostic line. The focused
CAN unit-test suite and debug Kotlin compilation must pass.
