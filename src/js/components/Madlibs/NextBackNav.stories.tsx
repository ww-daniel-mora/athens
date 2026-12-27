import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { NextBackNav } from './NextBackNav';

const meta = preview.meta({ component: NextBackNav });

export const BackAndNext = meta.story({ render: () => <NextBackNav onBack={() => {}} onNext={() => {}} /> });

// First field in a flow - nothing to go back to (title's own tab-handler
// owns entry, matching keyboard-driver's Shift+Tab-at-step-0 no-op).
export const FirstStepNoBack = meta.story({ render: () => <NextBackNav onNext={() => {}} backDisabled /> });

// Last field in a flow - "Next" here is really "Done"/"Finish".
export const LastStepFinish = meta.story({ render: () => <NextBackNav onBack={() => {}} onNext={() => {}} nextLabel="Finish" /> });
