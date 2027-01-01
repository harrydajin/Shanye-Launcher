#version 100
precision mediump float;
varying vec2 uv;
uniform sampler2D dayImage;
void main() {
    gl_FragColor = texture2D(dayImage, uv);
}
