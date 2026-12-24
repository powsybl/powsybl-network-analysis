# Short-circuit analysis

PowSyBl Open Short-Circuit provides an open-source implementation of the
[ShortCircuitAnalysis API from PowSyBl Core](inv:powsyblcore:*:*#simulation/shortcircuit/index).

It is written in Java and relies on [PowSyBl Open Load Flow](../index.md) for the network model
(buses, branches, generators, loads) and for the optional pre-fault load flow. The admittance matrix is factorized with a
sparse LU decomposition based on [KLU](http://faculty.cse.tamu.edu/davis/suitesparse.html) by default.

## Features

- Fault types handled through PowSyBl API, available on buses and on branches,
  with or without a fault impedance to ground:
  - Balanced faults (three-phase),
  - Unbalanced faults (single-phase to ground).
- Fault types handled through the [engines](using_the_engines.md):
  - Phase-to-phase faults,
  - Phase-to-phase to ground faults.
- Systematic analysis on all the buses of the network, available through the [engines](using_the_engines.md),
- Subtransient and transient studies.
- Direct, inverse and homopolar (zero-sequence) network models, using the Fortescue transformation for unbalanced faults.
- Fault current and voltage, feeder contributions and post-fault bus voltages.
- Modelling options for the admittance matrix: branch resistances and capacitances, loads, shunt compensators,
  tap changers at neutral position, and per-zone generator selection.
- Optional correction factors from the IEC 60909 standard.
- Import of short-circuit data from CGMES.

```{toctree}
---
maxdepth: 2
---
getting_started.md
parameters.md
faults_and_results.md
network_models.md
calculation_method.md
architecture.md
using_the_engines.md
```
