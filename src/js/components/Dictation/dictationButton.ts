import { MicrophoneIcon, StopIcon, XmarkCircleIcon } from '@/Icons/Icons';

/** Where a dictation is, or 'none' when there is none. */
export type DictationStage = 'none' | 'asking' | 'listening' | 'writing' | 'failed';

/** What a microphone button shows: the one that starts a dictation also ends it. */
export const dictationButton = (stage: DictationStage) => {
  switch (stage) {
    case 'asking':
      return { name: 'Cancel dictating', label: 'Cancel', Icon: XmarkCircleIcon, color: 'foreground.primary', disabled: false };
    case 'listening':
      return { name: 'Finish dictating', label: 'Done', Icon: StopIcon, color: 'error', disabled: false };
    default:
      return { name: 'Dictate', label: 'Dictate', Icon: MicrophoneIcon, color: undefined, disabled: stage !== 'none' };
  }
};
