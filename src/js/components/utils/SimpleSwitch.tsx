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
//
// Ark UI's visually-hidden style for the real <input type="checkbox"> (clip
// + 1px width/height, no `appearance` override) relies on the browser
// actually honoring that 1px size for a native form control. Some
// browser/OS/theme combinations instead render native checkbox/switch
// controls at their own enforced minimum size regardless of a tiny CSS
// width/height - reported live as a chunky, glossy, native-styled toggle
// (not this app's flat design) despite SwitchControl itself measuring
// correctly in headless Chromium/Firefox testing here. `appearance: none`
// is the standard, explicit fix for exactly this class of native-control
// override; harmless everywhere else since the input is already clipped to
// 1x1px and never meant to be seen.
const hiddenInputStyle = { appearance: 'none', WebkitAppearance: 'none', MozAppearance: 'none' } as React.CSSProperties;

export const SimpleSwitch = React.forwardRef<HTMLLabelElement, SimpleSwitchProps>(
  ({ isChecked, defaultChecked, onChange, children, ...rest }, ref) => {
    return (
      <SwitchRoot
        ref={ref}
        size="md"
        checked={isChecked}
        defaultChecked={defaultChecked}
        onCheckedChange={(details) => onChange && onChange(details.checked)}
        {...rest}
      >
        <SwitchHiddenInput style={hiddenInputStyle} />
        <SwitchControl />
        <SwitchLabel>{children}</SwitchLabel>
      </SwitchRoot>
    );
  }
);
