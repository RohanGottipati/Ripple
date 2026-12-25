package dev.ripple.domain.analysis;

import dev.ripple.domain.contract.InputSpec;
import dev.ripple.domain.contract.InputValue;
import dev.ripple.domain.contract.WorkflowContract;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** Compares declarations independently of their callers. */
public final class ContractDiffer {
    public List<ContractChange> diff(WorkflowContract baseline, WorkflowContract candidate) {
        var changes = new ArrayList<ContractChange>();
        for (String name : names(baseline.inputs().keySet(), candidate.inputs().keySet())) {
            InputSpec before = baseline.inputs().get(name);
            InputSpec after = candidate.inputs().get(name);
            if (before == null) {
                changes.add(change(ContractChange.Code.INPUT_ADDED, name, null, input(after)));
            } else if (after == null) {
                changes.add(change(ContractChange.Code.INPUT_REMOVED, name, input(before), null));
            } else {
                if (before.type() != after.type()) {
                    changes.add(change(ContractChange.Code.INPUT_TYPE_CHANGED, name, before.type().name(), after.type().name()));
                }
                if (before.required() != after.required()) {
                    changes.add(change(ContractChange.Code.INPUT_REQUIRED_CHANGED, name,
                            Boolean.toString(before.required()), Boolean.toString(after.required())));
                }
                if (!before.defaultValue().equals(after.defaultValue())) {
                    changes.add(new ContractChange(ContractChange.Code.INPUT_DEFAULT_CHANGED, name,
                            before.defaultValue().map(ContractDiffer::value), after.defaultValue().map(ContractDiffer::value)));
                }
            }
        }
        for (String name : names(baseline.secrets().keySet(), candidate.secrets().keySet())) {
            var before = baseline.secrets().get(name);
            var after = candidate.secrets().get(name);
            if (before == null) {
                changes.add(change(ContractChange.Code.SECRET_ADDED, name, null, Boolean.toString(after.required())));
            } else if (after == null) {
                changes.add(change(ContractChange.Code.SECRET_REMOVED, name, Boolean.toString(before.required()), null));
            } else if (before.required() != after.required()) {
                changes.add(change(ContractChange.Code.SECRET_REQUIRED_CHANGED, name,
                        Boolean.toString(before.required()), Boolean.toString(after.required())));
            }
        }
        for (String name : names(baseline.outputs(), candidate.outputs())) {
            if (!baseline.outputs().contains(name)) {
                changes.add(change(ContractChange.Code.OUTPUT_ADDED, name, null, "declared"));
            } else if (!candidate.outputs().contains(name)) {
                changes.add(change(ContractChange.Code.OUTPUT_REMOVED, name, "declared", null));
            }
        }
        return changes.stream().sorted(Comparator.comparing((ContractChange change) -> change.code().name())
                .thenComparing(ContractChange::field)).toList();
    }

    private static Set<String> names(Set<String> before, Set<String> after) {
        var names = new TreeSet<>(before);
        names.addAll(after);
        return names;
    }

    private static ContractChange change(ContractChange.Code code, String name, String before, String after) {
        return new ContractChange(code, name, Optional.ofNullable(before), Optional.ofNullable(after));
    }

    private static String input(InputSpec spec) {
        return spec.type() + ", required=" + spec.required() + ", default=" + spec.defaultValue().map(ContractDiffer::value).orElse("absent");
    }

    private static String value(InputValue input) {
        return input.kind() + input.normalizedLiteral().map(literal -> ": " + literal).orElse("");
    }
}
