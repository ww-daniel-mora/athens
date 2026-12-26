import * as React from 'react';
import { DatePicker, IconButton, Input, Portal } from '@chakra-ui/react';
import { parseDate, CalendarDate } from '@internationalized/date';
import { CalendarIcon } from '@/Icons/Icons';
import { usePointerCoarse } from '../hooks/usePointerCoarse';

export interface PropertyDatePickerProps {
  value: string;
  onChange: (isoDate: string) => void;
  id?: string;
  placeholder?: string;
}

// Stored value is a plain ISO date string ("" if unset) - the DateValue<->
// string conversion happens entirely here so ClojureScript callers never
// touch @internationalized/date directly. Legacy freeform :task/due-date
// strings (garbage or old bracket-wrapped dates from before this picker
// existed) fail to parse - treated as "no date selected" here rather than
// thrown; the raw string is still shown elsewhere (task summary text),
// this component just can't pre-fill a calendar selection for it. Picking
// a real date through this component overwrites it with a clean ISO
// string going forward.
const toDateValue = (iso: string): CalendarDate[] => {
  if (!iso) return [];
  try {
    return [parseDate(iso)];
  } catch {
    return [];
  }
};

export const PropertyDatePicker = (props: PropertyDatePickerProps) => {
  const { value, onChange, id, placeholder } = props;
  const isCoarse = usePointerCoarse();
  const iso = toDateValue(value)[0]?.toString() ?? '';
  const systemPicker = React.useRef<HTMLInputElement>(null);

  // The input holds what is being typed, and follows a value from elsewhere.
  React.useEffect(() => {
    const input = systemPicker.current;
    if (input && input.value !== iso) input.value = iso;
  }, [iso]);

  // A finger gets the system's date picker: it is built for thumbs and needs
  // no room on the page.
  if (isCoarse) {
    return (
      <Input
        type="date"
        id={id}
        size="sm"
        width="auto"
        aria-label={placeholder || 'Date'}
        ref={systemPicker}
        defaultValue={iso}
        // With a keyboard, a year is a date from its first digit on: 0002. Those
        // are below the minimum, and not what the person means yet.
        min="1000-01-01"
        onChange={(e) => e.target.validity.valid && onChange(e.target.value)}
      />
    );
  }

  return (
    <DatePicker.Root
      id={id}
      value={toDateValue(value)}
      // @zag-js/date-picker's own default is fixOnBlur: true - on blur it
      // "fixes" an un-parseable typed value by falling back to the
      // picker's internal focusedValue cursor, which itself defaults to
      // today the moment the field mounts with no real selection. This
      // field's own callers (task-creating-el/task-el, view.cljs) force a
      // blur on every Tab press to trigger *other* fields' blur-driven
      // commits - confirmed live, that forced blur was silently "fixing"
      // an untouched due-date field into a real today selection, even
      // though the input still showed the empty placeholder right up
      // until that Tab press. Disabling fixOnBlur here means blur simply
      // leaves an unparsed/empty input as no selection, which is what an
      // untouched field should mean.
      fixOnBlur={false}
      onValueChange={(details) => {
        const picked = details.value[0];
        onChange(picked ? picked.toString() : '');
      }}
    >
      <DatePicker.Control>
        <DatePicker.Input placeholder={placeholder} enterKeyHint="done" />
        {/* Without asChild the trigger wraps the button in one of its own. */}
        <DatePicker.Trigger asChild>
          <IconButton aria-label="Open calendar" size="xs" variant="ghost">
            <CalendarIcon />
          </IconButton>
        </DatePicker.Trigger>
      </DatePicker.Control>
      <Portal>
        <DatePicker.Positioner>
          <DatePicker.Content>
            <DatePicker.View view="day">
              <DatePicker.Header />
              <DatePicker.DayTable />
            </DatePicker.View>
            <DatePicker.View view="month">
              <DatePicker.Header />
              <DatePicker.MonthTable />
            </DatePicker.View>
            <DatePicker.View view="year">
              <DatePicker.Header />
              <DatePicker.YearTable />
            </DatePicker.View>
          </DatePicker.Content>
        </DatePicker.Positioner>
      </Portal>
    </DatePicker.Root>
  );
};
