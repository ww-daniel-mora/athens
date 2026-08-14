import * as React from 'react';
import { keyframes } from '@emotion/react';
import { Box } from '@chakra-ui/react';
import { HexColorPicker } from 'react-colorful';

const pulse = keyframes`
  from {
    transform: translate(-50%, -50%) scale(1) ;
  } to {
    transform: translate(-50%, -50%) scale(1.08);
  }
`;

// Extracted from the old ProfileSettingsDialog - same compact horizontal-strip
// layout (react-colorful's own default is a large vertical square panel).
const ColorPickerWrap = ({ children }: { children: React.ReactNode }) => (
  <Box
    css={{
      "& .react-colorful": {
        width: "8.5rem",
        height: "3rem",
        gap: "1rem",
        margin: "0",
        flexDirection: "row",
      },
      "& .react-colorful > *": {
        borderRadius: "0.5rem",
        height: "100%",
        flex: "0 0 4rem",
      },
      "& .react-colorful__saturation": {
        borderBottom: 0
      },
      "& .react-colorful__interactive:focus .react-colorful__pointer": {
        animation: `${pulse} 0.5s infinite alternate ease-in-out`
      },
    }}
  >
    {children}
  </Box>
);

export interface ProfileColorPickerProps {
  color: string;
  onChange: (color: string) => void;
}

export const ProfileColorPicker = ({ color, onChange }: ProfileColorPickerProps) => (
  <ColorPickerWrap>
    <HexColorPicker color={color} onChange={onChange} />
  </ColorPickerWrap>
);
