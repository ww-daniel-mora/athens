import React from 'react'
import { Box, Flex, Slider, Text } from '@chakra-ui/react'


function format (v) {
  return new Date(v).toUTCString();
}


export const TimeSlider = (props) => {
  const {min, max, onChange} = props;
  const [sliderValue, setSliderValue] = React.useState([min, max])

  return (
  <Box className="reveal-scope">
    <Slider.Root
      aria-label="Time range"
      value={sliderValue}
      min={min}
      max={max}
      onValueChange={({ value }) => {setSliderValue(value); onChange(value);}}>
      <Slider.Control>
        <Slider.Track><Slider.Range /></Slider.Track>
        <Slider.Thumb index={0}><Slider.HiddenInput /></Slider.Thumb>
        <Slider.Thumb index={1}><Slider.HiddenInput /></Slider.Thumb>
      </Slider.Control>
    </Slider.Root>
    {/* The dates of the two ends. */}
    <Flex className="time-slider-dates" layerStyle="revealOnHover" justifyContent="space-between" gap={2} fontSize="xs" color="foreground.secondary">
      <Text>{format(sliderValue[0])}</Text>
      <Text>{format(sliderValue[1])}</Text>
    </Flex>
  </Box>
  )
}
