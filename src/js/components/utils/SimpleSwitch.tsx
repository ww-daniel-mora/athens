import * as React from 'react';
import { SwitchRoot, SwitchHiddenInput, SwitchControl, SwitchLabel } from '@chakra-ui/react';

export interface SimpleSwitchProps {
  isChecked?: boolean;
  defaultChecked?: boolean;
  onChange?: (checked: boolean) => void;
  children?: React.ReactNode;
  [key: string]: any;
}

// v3's Switch is a compound API (Root/HiddenInput/Control/Thumb/Label) - SwitchControl already
// renders SwitchThumb internally by default (see Chakra's own switch.cjs), so only
// Root/HiddenInput/Control/Label need composing here. Keeps the old
// `<Switch isChecked={} onChange={fn}>{label}</Switch>` call shape - onChange here is called
// with a plain boolean (v3's checked, not the DOM event v2's onChange received), matching what
// every real call site already extracted from the event anyway.
export const SimpleSwitch = React.forwardRef<HTMLLabelElement, SimpleSwitchProps>(
  ({ isChecked, defaultChecked, onChange, children, ...rest }, ref) => {
    return (
      <SwitchRoot
        ref={ref}
        checked={isChecked}
        defaultChecked={defaultChecked}
        onCheckedChange={(details) => onChange && onChange(details.checked)}
        {...rest}
      >
        <SwitchHiddenInput />
        <SwitchControl />
        <SwitchLabel>{children}</SwitchLabel>
      </SwitchRoot>
    );
  }
);
