# Results

This page describes which statuses and values are written, depending on the configuration, on the validity of the
synchronous components and of the factors, and on the convergence of the load flows.

- A **state** is the pre-contingency state, a contingency, or an operator strategy applied before (preventive) or after
  (curative) a contingency.
- A **status** is written for each state and each computed synchronous component.
- A **value** is a sensitivity and its function reference.

## Computed synchronous components

The [`componentMode`](inv:powsyblcore:*:*:#param-lf-component-mode) load flow parameter selects the synchronous components to compute:

| `componentMode` | computed synchronous components |
|---|---|
| `MAIN_SYNCHRONOUS` | the main synchronous component |
| `MAIN_CONNECTED` (default) | all the synchronous components of the main connected component |
| `ALL_CONNECTED` | all the synchronous components of the network |

Only valid synchronous components are computed. A synchronous component without generator is not valid. In AC, neither is a
synchronous component without generator controlling voltage. A synchronous component that is not valid has no status, and its
elements are considered as outside the computed synchronous components.

## Written states

The [`operator-strategies-calculation-mode`](inv:powsyblcore:*:*:#param-sensi-operator-strategies-calculation-mode) sensitivity
analysis parameter selects the states:

| `operator-strategies-calculation-mode` | pre-contingency | preventive operator strategies | contingency | curative operator strategies |
|---|---|---|---|---|
| `NONE` (default) | status and values | - | status and values | - |
| `CONTINGENCIES_AND_OPERATOR_STRATEGIES` | status and values | status and values | status and values | status and values |
| `ONLY_OPERATOR_STRATEGIES` | status only | status and values | - | status and values |

Among these states, the contingency context of a factor selects the ones where its value is written:

| contingency context | states |
|---|---|
| `NONE` | pre-contingency and preventive operator strategies |
| `SPECIFIC` | the contingency and its curative operator strategies |
| `ALL` | all |

## Statuses

| status | meaning for the synchronous component | values of the factors monitoring one of its elements |
|---|---|---|
| `CONVERGED` | the state has been computed | written |
| `NO_CALCULATION` | the contingency and the operator strategy have no impact on the synchronous component | written, same as in the pre-contingency state |
| `MAX_ITERATION_REACHED`, `FAILED` | there is no result | not written |

The computed synchronous components are independent: a failure in one of them does not change the results of the others.

| failure | statuses |
|---|---|
| AC load flow of a contingency or of an operator strategy | load flow status, for this state only |
| AC load flow of the pre-contingency state | load flow status for the pre-contingency state, `FAILED` for all the other states of the synchronous component, which are not run |
| no valid synchronous component to compute | `FAILED` for all the states, with component numbers set to -1. No value is written at all |

An exception stops the whole analysis, for instance if a factor refers to an injection that does not exist or if the DC
solver fails.

## Values

When the state has a result, the value depends on where the variable and the monitored element (function) of the factor are:

| monitored element | variable | sensitivity | function reference |
|---|---|---|---|
| in a computed synchronous component | in the same synchronous component | computed | computed |
| in a computed synchronous component | anywhere else | 0 | computed |
| outside the computed synchronous components | in a computed synchronous component | 0 | `NaN` |
| outside the computed synchronous components | outside the computed synchronous components | `NaN` | `NaN` |

This table applies to each state separately:

- An element that is disconnected, or isolated from the slack bus, is considered as outside the computed synchronous
  components. It may be so in all the states, or only after a contingency or an action.
- When a contingency disconnects the monitored element and the variable is not in the same synchronous component, the
  sensitivity is always `NaN`.

A sensitivity below the threshold configured for its type is not written, and neither is its function reference. This also
applies to the zeros of the table above, but not to `NaN`.

A missing value is therefore either below its threshold or without result: the statuses of the state tell which
synchronous components have no result.

## Limitations

- When an action can connect two synchronous components, they are computed as a single one with a single status. In the
  states where they are not connected, the elements of the smaller one are considered as disconnected.
- In DC, the loss of the slack bus is ignored: a contingency with no other impact has the `NO_CALCULATION` status and the
  values of the pre-contingency state.
