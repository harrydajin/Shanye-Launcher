#version 100
attribute vec2 position;
uniform vec4 frame;
uniform vec4 crop;
varying vec2 uv;
void main() {
    gl_Position = vec4(frame.xy + position * frame.zw, 0., 1.);
    uv = crop.xy + (position * vec2(.5, -.5) + .5) * crop.zw;
}
