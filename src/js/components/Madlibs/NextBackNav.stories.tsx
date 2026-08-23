import * as React from 'react';
import { ChakraProvider } from '@chakra-ui/react';
import { theme } from '../../theme/theme';
import { NextBackNav } from './NextBackNav';

const withChakra = (children: React.ReactNode) => (
  <ChakraProvider value={theme}>{children}</ChakraProvider>
);

export const BackAndNext = () =>
  withChakra(<NextBackNav onBack={() => {}} onNext={() => {}} />);

// First field in a flow - nothing to go back to (title's own tab-handler
// owns entry, matching keyboard-driver's Shift+Tab-at-step-0 no-op).
export const FirstStepNoBack = () =>
  withChakra(<NextBackNav onNext={() => {}} backDisabled />);

// Last field in a flow - "Next" here is really "Done"/"Finish".
export const LastStepFinish = () =>
  withChakra(<NextBackNav onBack={() => {}} onNext={() => {}} nextLabel="Finish" />);
