import * as React from 'react';
import { CheckboxRoot, CheckboxHiddenInput, CheckboxControl, CheckboxLabel } from '@chakra-ui/react';

export interface SimpleCheckboxProps {
  isChecked?: boolean;
  defaultChecked?: boolean;
  onChange?: (checked: boolean) => void;
  children?: React.ReactNode;
  [key: string]: any;
}

// v3's Checkbox is a compound API (Root/HiddenInput/Control/Label), same
// shape as Switch (see SimpleSwitch.tsx) - CheckboxControl already renders
// CheckboxIndicator internally by default (see Chakra's own checkbox.js),
// so only Root/HiddenInput/Control/Label need composing here. Keeps the old
// `<Checkbox isChecked={} onChange={fn}>` call shape - onChange here is
// called with a plain boolean (v3's checked, not the DOM event v2's onChange
// received), matching what every real call site already extracted from the
// event anyway.
export const SimpleCheckbox = React.forwardRef<HTMLLabelElement, SimpleCheckboxProps>(
  ({ isChecked, defaultChecked, onChange, children, ...rest }, ref) => {
    return (
      <CheckboxRoot
        ref={ref}
        checked={isChecked}
        defaultChecked={defaultChecked}
        onCheckedChange={(details) => onChange && onChange(!!details.checked)}
        {...rest}
      >
        <CheckboxHiddenInput />
        <CheckboxControl
          borderWidth="var(--athens-check-edge)"
          borderRadius="var(--athens-check-corner)"
        />
        {children && <CheckboxLabel>{children}</CheckboxLabel>}
      </CheckboxRoot>
    );
  }
);
