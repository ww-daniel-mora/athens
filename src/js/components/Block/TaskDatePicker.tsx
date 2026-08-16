import * as React from 'react';
import { DatePicker, IconButton, Portal } from '@chakra-ui/react';
import { parseDate, CalendarDate } from '@internationalized/date';
import { CalendarIcon } from '@/Icons/Icons';

export interface TaskDatePickerProps {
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

export const TaskDatePicker = (props: TaskDatePickerProps) => {
  const { value, onChange, id, placeholder } = props;

  return (
    <DatePicker.Root
      id={id}
      value={toDateValue(value)}
      onValueChange={(details) => {
        const picked = details.value[0];
        onChange(picked ? picked.toString() : '');
      }}
    >
      <DatePicker.Control>
        <DatePicker.Input placeholder={placeholder} />
        {/* No children/icon here rendered as an empty, still-clickable
            button - confirmed live, a small blank box sitting next to the
            input. asChild + a real IconButton, the same pattern every
            other *Trigger in this codebase already needs (see the
            chakra-v3-migration memory: a Trigger without asChild renders
            its own wrapper element, which is also why this couldn't just
            be `<DatePicker.Trigger><CalendarIcon /></DatePicker.Trigger>`
            - that nests a real button inside Trigger's own <button>). */}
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
