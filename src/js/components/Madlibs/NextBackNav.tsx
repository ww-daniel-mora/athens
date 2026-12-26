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

// Back and Next buttons, for stepping through fields by touch. Only the stories
// use it: no screen has it.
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
