import type FridaJava from 'frida-java-bridge';

declare global {
    const Java: typeof FridaJava;
}
