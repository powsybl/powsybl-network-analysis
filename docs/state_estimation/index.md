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
connects are loaded together. Each of them still has its own status.

`analyseObservability` and `estimate` are implemented. Both aggregate the measurements in the
same way. With the same parameters, the observable islands of an estimation are therefore the
observable islands that the observability analysis returns. `detectBadData` throws an
`UnsupportedOperationException`.

Both operations write a summary of the measurements and the observability summary to the
`ReportNode` of the run parameters. An estimation also writes one line for each iteration of the
solver and the status of each synchronous component.

### Parameters

| Parameter | What the provider does with it |
|---|---|
| `voltageInitMode` | All modes are supported, through the voltage initializers of the load flow. With `PREVIOUS_VALUES`, a bus that has no voltage yet starts from the uniform value |
| `zeroInjectionMode` | `IGNORED` and `HIGH_CONFIDENCE_MEASUREMENT` are supported. `EQUALITY_CONSTRAINT` is refused |
| `busInjectionPolicy`, `duplicateMeasurementPolicy`, `relativeStandardDeviationFloor` | See [Measurements](#measurements) |
| `unobservablePolicy` | Applies to a synchronous component that is not fully observable, see [A network that is not fully observable](#a-network-that-is-not-fully-observable) |
| `componentMode` | Mapped to the component mode of the same name of the load flow. `MAIN_SYNCHRONOUS` is refused on a network with detailed DC equipment |
| `residualThreshold` | Compared with the absolute value of the normalized residual of each measurement |
| `writeResultsToNetwork` | The result is written to the network by the method the API provides |

`checkParameters` returns false for `EQUALITY_CONSTRAINT`, and for a `maxRealisticVoltage` that
is not above `minRealisticVoltage`, see [Specific parameters](#specific-parameters). `estimate`
throws an `IllegalArgumentException` for both.

### Specific parameters

The settings of the iteration and the range of realistic voltage magnitudes are specific to this
implementation. They are set with the `OpenStateEstimationParameters` extension of
`StateEstimationParameters`:

```java
StateEstimationParameters parameters = new StateEstimationParameters();
OpenStateEstimationParameters.create(parameters)
        .setMaxIterations(50)
        .setTolerance(1e-8);
```

| Parameter | Default | Meaning |
|---|---|---|
| `maxIterations` | 30 | The maximum number of iterations on one observable island. An island that reaches it ends `DID_NOT_CONVERGE` |
| `tolerance` | 1e-6 | The iteration has converged when the largest change of a state variable in one iteration is below this value, in per unit or radians |
| `maxStep` | 0.35 | The largest change that one iteration applies to a state variable, in per unit or radians. `Infinity` applies every step without scaling it down |
| `excludeCurrentsOnFirstIteration` | `true` | Whether the first iteration ignores current magnitude measurements |
| `minRealisticVoltage` | 0.5 | The lowest realistic voltage magnitude, in per unit. See [Checks on the estimated voltages](#checks-on-the-estimated-voltages) |
| `maxRealisticVoltage` | 2 | The highest realistic voltage magnitude, in per unit. It must be above `minRealisticVoltage` |

The default values can be changed in the `open-state-estimation-default-parameters` module of the
platform configuration.

`maxStep` and `excludeCurrentsOnFirstIteration` are safeguards of the iteration:

- `maxStep`: when the largest change of a state variable is above this value, every change of
  the iteration is scaled by the same factor, so the direction of the step is kept. This reduces
  the risk that an iteration started far from the solution overshoots and diverges.
- `excludeCurrentsOnFirstIteration`: the derivative of a current magnitude is undefined when the
  current is zero, and at a flat start the current is zero in every branch without shunt
  admittance. The other measurements must therefore determine the state without the current
  measurements.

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

## Observability

A bus is observable when the measurements determine its voltage magnitude, and its angle relative
to a reference bus. The observability analysis classifies the buses of a network into observable
islands and islands that are not observable. It uses only the type and the position of each
measurement. It does not use the measured values and solves no equations. Its result therefore
does not depend on whether an estimation would converge.

The analysis is topological, after Krumpholz, Clements and Davis (*Power System Observability: A
Practical Algorithm Using Network Topology*, IEEE Trans. PAS-99(4), 1980). It analyzes the
angles and the voltage magnitudes separately:

- Active power measurements make angles observable. Reactive power and voltage measurements make
  voltage magnitudes observable.
- A flow relates the two ends of its branch. An injection relates its bus to all neighboring
  buses.
- A set of buses is observable when its branches contain a spanning tree in which each branch is
  assigned a different measured quantity. A flow can only be assigned to its own branch. An
  injection can be assigned to any one branch at its bus.
- Reactive flows and injections give only the differences between voltage magnitudes. An
  observable island therefore also needs a voltage measurement.

A branch between two such trees is unobservable. A flow measured on that branch depends on the
unknown flow of the branch, and so does an injection at one of its ends. These measurements are
not used, and the trees are computed again without them, until no more branches become
unobservable. The remaining branches connect the buses into islands. No measurement that is used
in an island depends on a bus outside it, so the islands can be estimated separately.

The result of the analysis has these properties:

- An island is `OBSERVABLE` or `NON_OBSERVABLE`. `BORDER`, the third status of the Core API, is
  never returned. Buses that are not observable and that are connected to each other form one
  island.
- The reference bus of an observable island is the first of its buses that the load flow would
  use as a reference bus. If the island contains none, it is the first bus of the island.
- The unobservable branches are the branches inside an island that is not observable, and the
  branches between two islands.
- A measurement is critical when its island is not observable without it. An error in a critical
  measurement cannot be detected. Only `analyseObservability` searches for the critical
  measurements, because the search costs one computation per measured quantity.

The observability summary in the report and in the status text gives the number of observable
buses, of observable islands and of unobservable branches. These numbers count the buses and
branches of the network model of the load flow. They include the star bus and the legs of a
three-winding transformer, and the bus at the far end of a boundary line.

The analysis does not use:

- current magnitude measurements;
- the shunt admittances of branches and buses. With shunt admittances, reactive power also
  depends on the voltage magnitudes themselves. This dependence is weak, so an island still needs
  a voltage measurement;
- measurements at the connected end of a branch that is open at the other end.

The analysis is conservative. It can classify a bus as not observable although an estimation that
includes the bus has a gain matrix that is not singular. It can also classify a measurement as
critical although its redundancy after an estimation is above zero. The opposite cases occur only
for special values of the branch parameters, and for measurements that the analysis does not use.
The estimation also treats a redundancy below 1e-9 as zero. A measurement that is not critical
in this analysis can therefore have a redundancy of zero after an estimation.

## The estimation

The estimate is computed by a Gauss-Newton iteration on the normal equations.

The observability analysis runs first, and each observable island is then solved separately. The
problem of an island contains the measurements that are used in the island. Its unknowns are the
voltage magnitudes and the angles of its buses, without the angle of its reference bus. The
islands have no unknown and no measurement in common, so a failure on one island does not prevent
the estimation of the others.

One voltage angle per observable island is fixed as the reference. It is not estimated. A fully
observable synchronous component is one island, and its reference bus is the one the load flow
would use.

A branch that is open at one end still carries its charging current. A measurement at its connected
end is modeled with the open-branch terms of the load flow. If such a branch has no shunt
admittance, it carries no current. A current measurement at its connected end then does not depend
on the state, and its whole value remains in its residual.

### A network that is not fully observable

A synchronous component is fully observable when it is one observable island: every bus is
observable, and so is every branch that is connected at both ends. A component in which every bus
is observable, but in two islands, is not fully observable, because the angle difference between
the two islands is unknown.

`unobservablePolicy` selects the result for a synchronous component that is not fully observable:

- `ESTIMATE_OBSERVABLE_ISLANDS`, the default: every observable island of the component is solved.
- `SKIP_COMPONENT`: the status of the component is `UNOBSERVABLE`, and none of its islands is
  solved.
- `THROW`: a `PowsyblException` is thrown.

### Checks on the estimated voltages

The unknowns of a bus are its voltage magnitude `v` and its angle `phi`. Every power and current
of the measurement model has the same value at `(v, phi)` and at `(-v, phi + 180 degrees)`. The
iteration can therefore converge to a negative voltage magnitude at a bus.

When the iteration on an island has converged, the estimator replaces each negative magnitude by
its absolute value and shifts the angle of that bus by 180 degrees. The powers and currents do
not change. The residual of a voltage measurement at such a bus does change, so in that case the
island is iterated again from the new state. The second run has the same maximum number of
iterations, and the iteration count of the island is the sum of both runs.

The estimator then compares each voltage magnitude of the island with the realistic range. The
range is set with the `minRealisticVoltage` and `maxRealisticVoltage` parameters, and its default
is the default range of the load flow. The star bus of a three-winding transformer and the bus at
the far end of a boundary line are not checked. If a voltage magnitude is outside the range, the
island ends `FAILED`. The status text lists the buses that are outside the range, with their
voltage magnitudes.

Such a state can be caused by an error in a critical measurement. The estimate reproduces a
critical measurement exactly, so its residual is zero and a bad data detection cannot find the
error. The range check finds the error only when the estimated voltage magnitude is outside the
range.

## Results

| In the result | What it holds |
|---|---|
| `ComponentResult` | One per synchronous component, with its own status, iteration count, objective function value and reference buses. A component has one reference bus per island that the result contains, sorted by decreasing number of buses of their island |
| `BusResult` | One per bus of the bus view that is in an island that the result contains, with its voltage and the power of its equipment. The active and reactive power have the sign and scope of `Bus.getP()` and `Bus.getQ()`: positive for consumption, and the reactive power includes the shunt compensators of the bus. They are `NaN` at a bus with an unobservable branch, because the flow of that branch is unknown. The star bus of a three-winding transformer and the bus at the far end of a boundary line do not exist in the network and are left out |
| `BranchResult` | Lines, two-winding transformers, tie lines, and boundary lines that are not part of a tie line. For such a boundary line, side 1 is the network side. A branch that is unobservable, or outside the islands that the result contains, has no result |
| `ThreeWindingsTransformerResult` | The three legs. The values of a leg without an estimate are `NaN` |
| `InjectionResult` | A shunt compensator, computed from the voltage at its bus. A generator, load or other device when it is the only one at its bus. The estimate gives only the sum of the devices of a bus, so devices that share a bus are not reported. Their sum is in the `BusResult` |
| `MeasurementResult` | One per IIDM measurement that is used in an island that the result contains, in the sign convention of that IIDM measurement. IIDM measurements that were summed into a bus injection or merged as duplicates all carry the values of the summed or merged measurement |
| `QuantityAccuracy` | The standard deviation of each estimated voltage magnitude. The accuracy of flows and injections is not reported yet |

A component whose status is not `ESTIMATED` contributes only its `ComponentResult`. A component
that is `ESTIMATED` contributes the results of its estimated islands.

Three values of the result are computed as follows:

- The objective function value of a `ComponentResult` is the weighted sum of squared residuals.
  It is `NaN` for a component that is not `ESTIMATED`.
- The standard deviation in a `QuantityAccuracy` comes from the diagonal of the inverse of the
  gain matrix. It depends on the position of the meters and on the standard deviation of each one.
- The normalized residual of a `MeasurementResult` is the residual divided by the standard
  deviation of the residual.

### Status of a component

Each observable island that is solved ends with one of three statuses:

- `ESTIMATED`: the iteration met the tolerance, and every voltage magnitude is realistic.
- `DID_NOT_CONVERGE`: the maximum number of iterations was reached before the tolerance was met,
  and the iteration was not stopped as diverging.
- `FAILED`, in one of four cases:
  - The weighted sum of squared residuals grew in two successive iterations. Gauss-Newton on a
    non-linear model can overshoot once and recover, so one worse iteration is tolerated. Two in
    a row are treated as divergence, and the iteration is stopped.
  - A derivative, a residual or a state update is not a finite number.
  - The gain matrix cannot be factorized. The observability analysis has classified the island
    as observable, so the cause is numerical, and the status text states this.
  - The iteration converged to a state with a voltage magnitude outside the realistic range, see
    [Checks on the estimated voltages](#checks-on-the-estimated-voltages).

An island is *estimated* when it ended `ESTIMATED`. The state at which an iteration stopped
without converging is not an estimate, so it is not returned. The load flow follows the same
rule. By default it does not update the network when its iteration did not converge.

The status of a `ComponentResult` is the status of the observable island of the component that
has the most buses. Of two islands with the same number of buses, the one with the lower number
is taken. A fully observable synchronous component is one island, so its status is the status of
that island.

- `ESTIMATED`: the result contains every estimated island of the component. Other observable
  islands of the component may not be estimated. Those are not in the result.
- `DID_NOT_CONVERGE` or `FAILED`: the result contains no island of the component, even if an
  island with fewer buses is estimated.
- `UNOBSERVABLE`: no island of the component was solved. Either the component has no observable
  island, or it is not fully observable and the policy is `SKIP_COMPONENT`. A singular gain
  matrix never gives this status.

The status text of a `ComponentResult` depends on its status and on its islands:

- It is empty when every observable island of the component is estimated and the network is
  fully observable.
- For an `ESTIMATED` component of a network that is not fully observable, it starts with the
  observability summary.
- With one observable island, it is the reason of a `FAILED` status, and it is empty for
  `DID_NOT_CONVERGE`.
- With several observable islands, it gives the number of islands that are not estimated, and
  the reason for the one of them that has the most buses.
- For `UNOBSERVABLE`, it is the observability summary.

### Observability result

`analyseObservability` returns an `ObservabilityResult` of the Core API. Its status is always
`COMPLETED`. The analysis of a network that has no observable island is also completed, and all
its islands are `NON_OBSERVABLE`.

| In the result | What it holds |
|---|---|
| `ObservableIsland` | The buses of the bus view in one island, with the status `OBSERVABLE` or `NON_OBSERVABLE`. The islands are numbered from 1 over all synchronous components. These numbers can differ from the island numbers in the status text and in the report of an estimation. There, the numbering starts at 1 for each synchronous component, or for each group of synchronous components that detailed DC equipment connects. The star bus of a three-winding transformer and the bus at the far end of a boundary line do not exist in the network, so they are not in the result |
| `ElementObservability` of a branch | A line, a two-winding transformer, a tie line or a boundary line is observable when the buses it is connected to are in the same observable island. A three-winding transformer is observable when its three legs are. A branch between two observable islands is unobservable, because the angle difference between the two islands is unknown |
| `ElementObservability` of an injection | A generator, a load, a shunt compensator or another device is observable when its bus is in an observable island |
| `QuantityRedundancy` | One per measured quantity that the analysis uses, see below |

`QuantityRedundancy.isRedundant()` is `false` for a critical measurement. The analysis works on
flows and bus injections. The redundancy of such a measurement is assigned to IIDM equipment as
follows:

- A flow measurement: to its branch, at the measured side. A three-winding transformer has one
  entry per leg. A boundary line is an injection in IIDM, so its entry has no side.
- A bus injection: to every device of the bus that the injection accounts for. The analysis knows
  only the sum of the powers of these devices.
- A voltage measurement: to every device and shunt compensator of the bus. The IIDM observability
  extensions have a voltage quality only on injections, and the result follows them.

A quantity has no entry in these cases:

- it has no measurement;
- its measurement is not used;
- it is a current magnitude;
- it is a flow at the connected end of a branch that is open at the other end;
- it is the voltage of a bus that has no device and no shunt compensator.

With the bus injection policy `SUM_METERED`, a device without measurement is part of the bus
injection with a power of zero, so it has the entry of that injection.

IIDM measurements that were merged as duplicates count as one measurement, as they do in the
estimation. All of them are critical when the merged measurement is critical. With the duplicate
measurement policy `KEEP_ALL`, each of them is a measurement of its own, and none of them is
critical.

Equipment that is disconnected, or outside the components in scope, has no entry in the result.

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
  island ends `FAILED`.
- Estimating buses that the observability analysis classifies as not observable. The estimation
  uses the result of the analysis, which is conservative. A network without a voltage measurement
  is not estimated. Two islands that are related only by current magnitude measurements are
  solved separately. In both cases the gain matrix of the full AC model can be non-singular. The
  estimator does not factorize it under any `unobservablePolicy`.
- The cost of the observability analysis on a network with many unobservable branches. The
  analysis computes its trees again each time it finds unobservable branches. When the first
  computation finds none, the analysis ends there. Otherwise its cost grows with the number of
  computations. A chain of buses that has an injection measurement at every bus except its two
  ends, and no other measurement, needs one computation per branch. The cost then grows with the
  cube of the length of the chain.
- An accuracy per island. The islands are solved separately, but the standard deviations and the
  normalized residuals are computed with one factorization of the gain matrix over all islands
  that the result contains. When that factorization fails, the standard deviations of all islands
  are `NaN`.
- Returning the estimated islands of a synchronous component whose island with the most buses is
  not estimated.
- The cost of estimating a network with many observable islands. Each island is solved
  separately, but each iteration still computes the Jacobian matrix of the whole network.
- Writing the observability to the IIDM observability extensions.
