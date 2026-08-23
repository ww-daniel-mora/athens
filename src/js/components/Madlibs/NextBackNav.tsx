import * as React from 'react';
import { HStack, IconButton } from '@chakra-ui/react';
import { motion, useReducedMotion } from 'framer-motion';
import { ChevronLeftIcon, ChevronRightIcon } from '@/Icons/Icons';

export interface NextBackNavProps {
  onBack?: () => void;
  onNext: () => void;
  backDisabled?: boolean;
  nextLabel?: string;
}

// The tap-driven fallback for athens.madlibs.stepper's free-text fields
// (title, tags) specifically - structured fields (assignee, priority,
// due-date) auto-advance directly from their own commit callback and
// never need this (doc/adr/0028-mobile-responsive-web.md's Rule 2:
// Typeform's mechanism, not a mandatory button on every field). Only
// rendered on a coarse pointer (see usePointerCoarse) - desktop keeps Tab.
// 44x44 touch targets (WCAG 2.5.5), whileTap not whileHover (a coarse
// pointer has no hover) - see the Framer Motion gesture guidance already
// cited in MOBILE_READINESS_ROADMAP.md.
export const NextBackNav = (props: NextBackNavProps) => {
  const { onBack, onNext, backDisabled, nextLabel = 'Next' } = props;
  const reduceMotion = useReducedMotion();
  const tapProps = reduceMotion ? {} : { whileTap: { scale: 0.97 } };

  return (
    <HStack gap={2} justify="flex-end">
      <IconButton
        as={motion.button}
        {...tapProps}
        aria-label="Back"
        onClick={onBack}
        disabled={backDisabled || !onBack}
        variant="outline"
        minW="44px"
        minH="44px"
      >
        <ChevronLeftIcon />
      </IconButton>
      <IconButton
        as={motion.button}
        {...tapProps}
        aria-label={nextLabel}
        onClick={onNext}
        variant="solid"
        minW="44px"
        minH="44px"
      >
        <ChevronRightIcon />
      </IconButton>
    </HStack>
  );
};
