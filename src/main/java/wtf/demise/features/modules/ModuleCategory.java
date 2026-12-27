package wtf.demise.features.modules;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum ModuleCategory {

    Combat("Combat"),
    Legit("Legit"),
    Movement("Movement"),
    Cosmetics("Cosmetics"),
    Misc("Misc"),
    Visual("Visuals");

    private final String name;

}