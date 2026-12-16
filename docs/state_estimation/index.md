# State estimation

An AC weighted least squares state estimator. It uses the same network model, equation terms
and linear algebra as the load flow.

```{warning}
The state estimator is a **beta feature** under active development. Future releases may introduce
breaking changes without backward compatibility.
```

## Running it

The state estimator is provided by the `powsybl-open-state-estimation` module:

```xml
<dependency>
    <groupId>com.powsybl</groupId>
    <artifactId>powsybl-open-state-estimation</artifactId>
    <version>${powsybl-network-analysis.version}</version>
</dependency>
```

PowSyBl Core defines a
[state estimation API](inv:powsyblcore:*:*#simulation/state_estimation/index). The API does not
depend on a solver. It defines three operations that a provider implements,
`analyseObservability`, `estimate` and `detectBadData`, and the parameters and results they use.
`OpenStateEstimationProvider` is such a provider. It is registered under the name
`OpenStateEstimation`:

```java
StateEstimationResult result = StateEstimation.find("OpenStateEstimation")
        .estimate(network, new StateEstimationParameters());
```

The measurements are read from the `Measurements` extension of the equipment of the network, see
[Measurements](#measurements). Each synchronous component in scope is estimated separately, in
the bus view. When the network holds detailed DC equipment, the synchronous components that it
connects are estimated together.

Only `estimate` is implemented. `analyseObservability` and `detectBadData` throw an
`UnsupportedOperationException`.

### Parameters

| Parameter | What the provider does with it |
|---|---|
| `voltageInitMode` | All modes are supported, through the voltage initializers of the load flow. With `PREVIOUS_VALUES`, a bus that has no voltage yet starts from the uniform value |
| `zeroInjectionMode` | `IGNORED` and `HIGH_CONFIDENCE_MEASUREMENT` are supported. `EQUALITY_CONSTRAINT` is refused |
| `busInjectionPolicy`, `duplicateMeasurementPolicy`, `relativeStandardDeviationFloor` | See [Measurements](#measurements) |
| `unobservablePolicy` | When the measurements do not determine the state at every bus of a component, the whole component is reported `UNOBSERVABLE`, or an exception is thrown under `THROW`. Its observable islands are not estimated separately, so `ESTIMATE_OBSERVABLE_ISLANDS`, the default, behaves as `SKIP_COMPONENT` |
| `componentMode` | Mapped to the component mode of the same name of the load flow. `MAIN_SYNCHRONOUS` is refused on a network with detailed DC equipment |
| `residualThreshold` | Compared with the absolute value of the normalized residual of each measurement |
| `writeResultsToNetwork` | The result is written to the network by the method the API provides |

`checkParameters` returns false for `EQUALITY_CONSTRAINT`, which is the only setting `estimate`
refuses.

### Specific parameters

The settings of the iteration are specific to this implementation. They are set with the
`OpenStateEstimationParameters` extension of `StateEstimationParameters`:

```java
StateEstimationParameters parameters = new StateEstimationParameters();
OpenStateEstimationParameters.create(parameters)
        .setMaxIterations(50)
        .setTolerance(1e-8);
```

| Parameter | Default | Meaning |
|---|---|---|
| `maxIterations` | 30 | The maximum number of iterations. When it is reached, the run ends `DID_NOT_CONVERGE` |
| `tolerance` | 1e-6 | The iteration has converged when the largest change of a state variable in one iteration is below this value, in per unit or radians |
| `maxStep` | 0.35 | The largest change that one iteration applies to a state variable, in per unit or radians. `Infinity` applies every step without scaling it down |
| `excludeCurrentsOnFirstIteration` | `true` | Whether the first iteration ignores current magnitude measurements |

The default values can be changed in the `open-state-estimation-default-parameters` module of the
platform configuration.

The last two parameters are safeguards of the iteration:

- `maxStep`: when the largest change of a state variable is above this value, every change of
  the iteration is scaled by the same factor, so the direction of the step is kept. This reduces
  the risk that an iteration started far from the solution overshoots and diverges.
- `excludeCurrentsOnFirstIteration`: the derivative of a current magnitude is undefined when the
  current is zero, and at a flat start the current is zero in every branch without shunt
  admittance. The other measurements must therefore determine the state without the current
  measurements.

### Reports

The provider writes the following to the `ReportNode` of the run parameters, for each component
or group of components that is estimated:

- the number of measurements built from the IIDM measurements of the network, with the number of
  IIDM measurements that were ignored for each reason, merged as duplicates or summed into bus
  injections;
- one line for each iteration of the solver;
- the status and the number of iterations of the estimation, with the objective function value
  when the status is `ESTIMATED` and the reason when it is not.

The line of an iteration gives:

- the objective function value at the state that the iteration started from;
- the largest change of a state variable that the iteration computed, with the type and the bus
  of that variable. The change is in per unit for a voltage magnitude (`BUS_V`) and in radians
  for a voltage angle (`BUS_PHI`);
- the step size, when the largest change is above the `maxStep` parameter. The solver then
  multiplies every change by the step size.

```text
Iteration 1: objective function value=676464.028756, largest state change=0.303658 (BUS_PHI of bus VL14_0)
Iteration 2: objective function value=6432.413963, largest state change=0.023823 (BUS_PHI of bus VL14_0)
```

The solver also logs these values at debug level.

### Results

| In the result | What it holds |
|---|---|
| `ComponentResult` | One per synchronous component. Components estimated together have the same status and iteration count. Each has its own reference bus and objective function value |
| `BusResult` | One per bus of the bus view, with its voltage and the power of its equipment. The active and reactive power have the sign and scope of `Bus.getP()` and `Bus.getQ()`: positive for consumption, and the reactive power includes the shunt compensators of the bus. The star bus of a three-winding transformer and the bus at the far end of a boundary line do not exist in the network and are left out |
| `BranchResult` | Lines, two-winding transformers, tie lines, and boundary lines that are not part of a tie line. For such a boundary line, side 1 is the network side |
| `ThreeWindingsTransformerResult` | The three legs. The values of a leg without an estimate are `NaN` |
| `InjectionResult` | A shunt compensator, computed from the voltage at its bus. A generator, load or other device when it is the only one at its bus. The estimate gives only the sum of the devices of a bus, so devices that share a bus are not reported. Their sum is in the `BusResult` |
| `MeasurementResult` | One per IIDM measurement that the estimation used, in the sign convention of that IIDM measurement. IIDM measurements that were summed into a bus injection or merged as duplicates all carry the values of the summed or merged measurement |
| `QuantityAccuracy` | The standard deviation of each estimated voltage magnitude. The accuracy of flows and injections is not reported yet |

A component whose status is not `ESTIMATED` contributes only its `ComponentResult`, because the
state at which its iteration stopped is not an estimate.

Three values of the result are computed as follows:

- The objective function value of a `ComponentResult` is the weighted sum of squared residuals.
- The standard deviation in a `QuantityAccuracy` comes from the diagonal of the inverse of the
  gain matrix. It depends on the position of the meters and on the standard deviation of each one.
- The normalized residual of a `MeasurementResult` is the residual divided by the standard
  deviation of the residual.

## Measurements

The estimator uses these types of IIDM measurement:

| Type | Where | Unit |
|---|---|---|
| `VOLTAGE` | At a terminal of a piece of equipment. It is the voltage magnitude of the bus of that terminal | kV |
| `ACTIVE_POWER`, `REACTIVE_POWER` | At one side of a branch, or at the terminal of a device | MW, MVar |
| `CURRENT` | At one side of a branch | A |

A device is a piece of equipment that injects power at a bus: a load, a generator, a battery, a
converter station, a static var compensator or the AC side of an AC/DC converter.

A power measurement follows the convention of an IIDM terminal. A positive value is power that
flows from the bus into the equipment, as `Terminal.getP()` returns it. Check the sign convention
of a measurement source before its values are stored in the network. For example, a meter at a
generator often reports generation as a positive value, which is the opposite sign.

The estimator ignores a measurement:

- that is flagged as not valid;
- whose value is not a finite number;
- whose standard deviation is not a positive finite number;
- of another type;
- on equipment with several terminals, when it has no side;
- on equipment that is outside the estimated component or not part of the network model.

The report gives the number of ignored measurements for each reason.

### Power measurements

A power measurement on a line or on a transformer is a flow at that side. A boundary line counts
as a branch, alone or as part of a tie line.

The power measurements of the devices of a bus are summed into one injection of that bus.
`busInjectionPolicy` decides what happens when some devices of the bus have no measurement.
By default no injection is formed, and the measurements of the other devices of that bus are
ignored.

A measurement on a shunt compensator is not used. A shunt compensator is part of the network
model, so the injection of its bus does not include its power.

Of an AC/DC converter only the measurement at the AC terminal is used. Nothing on its DC side is
estimated.

### Zero injections

A bus without any device injects no power. By default this is entered as a measurement of value
zero with a small standard deviation. `zeroInjectionMode` can be set to ignore it. The star bus of
a three-winding transformer is always such a bus.

### Several measurements of the same quantity

Two measurements of the same quantity at the same place differ in their value and in their
standard deviation. By default they are merged by inverse variance. `duplicateMeasurementPolicy`
can be set to keep both instead.

Several measurements of the same quantity on one device are handled differently. They are always
merged by inverse variance into one measurement of that device, before the devices are summed
into the bus injection. The policy does not apply to them.

Merging assumes that the measurements agree. When merged measurements are more than three
standard deviations apart, a warning is logged, because the merged value then lies between them
with a smaller standard deviation than either.

### Standard deviation floor

With `relativeStandardDeviationFloor`, the standard deviation of a measurement is at least this
fraction of its absolute value. The floor grows with the measurement that it applies to. A grossly
wrong measurement therefore gets a larger standard deviation and a smaller normalized residual,
which can hide it from a bad data detection.

## The estimation

The estimate is computed by a Gauss-Newton iteration on the normal equations.

One voltage angle per synchronous component is fixed as the reference. It is not estimated.

A branch that is open at one end still carries its charging current. A measurement at its connected
end is modeled with the open-branch terms of the load flow. If such a branch has no shunt
admittance, it carries no current. A current measurement at its connected end then does not depend
on the state, and its whole value remains in its residual.

## How a run can end

The status of a `ComponentResult` is `ESTIMATED` when the iteration met the tolerance. The three
other statuses are kept apart, because each requires a different reaction from the user:

- `UNOBSERVABLE`: the gain matrix could not be factorized. This happens when the measurements do
  not determine the state. Two cases are detected before any factorization, because round-off can
  let a numerical factorization succeed on them. The first is when no measurement depends on any
  state variable. The second is when the measurements of a group of buses relate their angles to
  each other but not to a reference bus.
- `FAILED`: the weighted sum of squared residuals grew in two successive iterations. Gauss-Newton
  on a non-linear model can overshoot once and recover, so one worse iteration is tolerated. Two
  in a row are treated as divergence, and the run is stopped. This status tells a diverging run
  from one that only converges slowly. A run also ends `FAILED` when a derivative, a residual or
  a state update is not a finite number.
- `DID_NOT_CONVERGE`: the maximum number of iterations was reached before the tolerance was met,
  and the run was not stopped as diverging.

The status text of the `ComponentResult` explains why a run ended `UNOBSERVABLE` or `FAILED`. It
is empty otherwise.

## Limitations

- Branches without impedance. The load flow handles such a branch by making the flow through it
  an unknown. The estimator does not do that yet. A branch enters the gain matrix with the square
  of its admittance, and below a certain impedance the iteration diverges. The provider therefore
  loads the network with a minimum impedance of 1e-6 per unit. On the IEEE 14 bus network, with
  the impedance of one line that carries 186 MW set to zero, the voltages are then recovered to
  1e-7 per unit. This is adequate for a few such lines, but not for a network loaded at breaker
  level. A network of four substations loaded with its eleven switches lost 4e-6 per unit of
  accuracy with this minimum impedance, and diverged with 1e-7. A node-breaker network is
  therefore estimated through its bus view.
- A current magnitude measurement on a closed branch that carries no current at the estimated state.
  The derivative of the current magnitude is undefined there, as it is at a flat start, and the
  run ends `FAILED`.
